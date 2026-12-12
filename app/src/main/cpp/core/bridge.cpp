// SPDX-License-Identifier: AGPL-3.0-only
//
// The only code in the app that talks to libchiaki. Everything crosses the JNI boundary as
// primitives, strings and byte arrays so the Kotlin side never depends on library structs.

#include <jni.h>

#include <arpa/inet.h>
#include <netinet/in.h>
#include <netinet/ip.h>
#include <sys/socket.h>

#include <atomic>
#include <condition_variable>
#include <mutex>
#include <set>
#include <thread>
#include <cstdlib>
#include <cstring>
#include <string>

#include <chiaki/common.h>
#include <chiaki/controller.h>
#include <chiaki/discoveryservice.h>
#include <chiaki/log.h>
#include <chiaki/opusencoder.h>
#include <chiaki/orientation.h>
#include <chiaki/regist.h>
#include <chiaki/remote/holepunch.h>
#include <chiaki/session.h>

extern "C" {
#include "audio-decoder.h"
#include "audio-output.h"
#include "log.h"
#include "video-decoder.h"

// Symbols the chiaki-ng Android helpers expect from their host library.
JavaVM *global_vm = nullptr;
JNIEnv *attach_thread_jni();
jobject jnistr_from_ascii(JNIEnv *env, const char *str);
}

#define NATIVE(name) Java_app_farsofa_vr_core_Native_##name

namespace {

ChiakiLog g_log;
std::string g_log_directory;

// JNIEnv for the current thread; detaches on scope exit only if this scope attached it.
struct ScopedEnv
{
	JNIEnv *env = nullptr;
	bool attached = false;

	ScopedEnv()
	{
		if(global_vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK)
			return;
		if(global_vm->AttachCurrentThread(&env, nullptr) == JNI_OK)
			attached = true;
		else
			env = nullptr;
	}

	~ScopedEnv()
	{
		if(env && env->ExceptionCheck())
		{
			env->ExceptionDescribe();
			env->ExceptionClear();
		}
		if(attached)
			global_vm->DetachCurrentThread();
	}
};

// Console strings (nicknames, app titles) are UTF-8 but not guaranteed to be valid modified UTF-8,
// so they are decoded on the Java side instead of going through NewStringUTF.
jstring utf8_string(JNIEnv *env, const char *str)
{
	if(!str)
		return nullptr;
	jsize len = static_cast<jsize>(strlen(str));
	jbyteArray bytes = env->NewByteArray(len);
	env->SetByteArrayRegion(bytes, 0, len, reinterpret_cast<const jbyte *>(str));
	jclass string_class = env->FindClass("java/lang/String");
	jmethodID ctor = env->GetMethodID(string_class, "<init>", "([BLjava/lang/String;)V");
	jstring charset = env->NewStringUTF("UTF-8");
	jstring result = static_cast<jstring>(env->NewObject(string_class, ctor, bytes, charset));
	env->DeleteLocalRef(charset);
	env->DeleteLocalRef(bytes);
	env->DeleteLocalRef(string_class);
	return result;
}

std::string to_std_string(JNIEnv *env, jstring str)
{
	if(!str)
		return {};
	const char *chars = env->GetStringUTFChars(str, nullptr);
	std::string result(chars ? chars : "");
	if(chars)
		env->ReleaseStringUTFChars(str, chars);
	return result;
}

jbyteArray to_byte_array(JNIEnv *env, const void *data, size_t size)
{
	jbyteArray array = env->NewByteArray(static_cast<jsize>(size));
	env->SetByteArrayRegion(array, 0, static_cast<jsize>(size), static_cast<const jbyte *>(data));
	return array;
}

// Copies a Java byte array into a fixed-size buffer. Fails if the lengths differ.
bool copy_exact(JNIEnv *env, jbyteArray array, void *out, size_t size)
{
	if(!array || static_cast<size_t>(env->GetArrayLength(array)) != size)
		return false;
	env->GetByteArrayRegion(array, 0, static_cast<jsize>(size), static_cast<jbyte *>(out));
	return true;
}

// ---------------------------------------------------------------------------------------------
// Discovery

const int DISCOVERY_FIELDS = 7;

struct Discovery
{
	ChiakiDiscoveryService service;
	jobject listener;
	jmethodID on_hosts;

	// Many home Wi-Fi networks pass the headset's broadcast pings to the console only now and then, so a
	// console seen once (or remembered from an earlier session) is also pinged at its own address.
	std::mutex direct_mutex;
	std::condition_variable direct_cond;
	std::set<std::string> direct_hosts;
	bool direct_stop = false;
	std::thread direct_thread;
};

static void discovery_remember_host(Discovery *discovery, const char *addr)
{
	if(!addr || !*addr)
		return;
	in_addr parsed = {};
	if(inet_pton(AF_INET, addr, &parsed) != 1)
		return;
	std::lock_guard<std::mutex> lock(discovery->direct_mutex);
	if(discovery->direct_hosts.size() < 16)
		discovery->direct_hosts.insert(addr);
}

static void discovery_direct_pings(Discovery *discovery)
{
	std::unique_lock<std::mutex> lock(discovery->direct_mutex);
	while(!discovery->direct_stop)
	{
		std::set<std::string> hosts = discovery->direct_hosts;
		lock.unlock();
		for(const std::string &host : hosts)
		{
			sockaddr_in addr = {};
			addr.sin_family = AF_INET;
			if(inet_pton(AF_INET, host.c_str(), &addr.sin_addr) != 1)
				continue;
			ChiakiDiscoveryPacket packet = {};
			packet.cmd = CHIAKI_DISCOVERY_CMD_SRCH;
			packet.protocol_version = CHIAKI_DISCOVERY_PROTOCOL_VERSION_PS5;
			addr.sin_port = htons(CHIAKI_DISCOVERY_PORT_PS5);
			chiaki_discovery_send(&discovery->service.discovery, &packet, reinterpret_cast<sockaddr *>(&addr), sizeof(addr));
			packet.protocol_version = CHIAKI_DISCOVERY_PROTOCOL_VERSION_PS4;
			addr.sin_port = htons(CHIAKI_DISCOVERY_PORT_PS4);
			chiaki_discovery_send(&discovery->service.discovery, &packet, reinterpret_cast<sockaddr *>(&addr), sizeof(addr));
		}
		lock.lock();
		discovery->direct_cond.wait_for(lock, std::chrono::milliseconds(500), [discovery] { return discovery->direct_stop; });
	}
}

void discovery_cb(ChiakiDiscoveryHost *hosts, size_t hosts_count, void *user)
{
	auto *discovery = static_cast<Discovery *>(user);
	ScopedEnv scoped;
	JNIEnv *env = scoped.env;
	if(!env)
		return;

	jclass string_class = env->FindClass("java/lang/String");
	jobjectArray array = env->NewObjectArray(static_cast<jsize>(hosts_count * DISCOVERY_FIELDS), string_class, nullptr);
	for(size_t i = 0; i < hosts_count; i++)
	{
		ChiakiDiscoveryHost *host = &hosts[i];
		discovery_remember_host(discovery, host->host_addr);
		const char *fields[DISCOVERY_FIELDS] = {
			chiaki_discovery_host_state_string(host->state),
			host->host_addr,
			host->host_name,
			host->host_type,
			host->host_id,
			chiaki_discovery_host_is_ps5(host) ? "1" : "0",
			host->running_app_name,
		};
		for(int f = 0; f < DISCOVERY_FIELDS; f++)
		{
			jstring value = utf8_string(env, fields[f]);
			env->SetObjectArrayElement(array, static_cast<jsize>(i * DISCOVERY_FIELDS + f), value);
			if(value)
				env->DeleteLocalRef(value);
		}
	}
	env->CallVoidMethod(discovery->listener, discovery->on_hosts, array);
	env->DeleteLocalRef(array);
	env->DeleteLocalRef(string_class);
}

// ---------------------------------------------------------------------------------------------
// Registration

struct Regist
{
	ChiakiRegist regist;
	jobject listener;
	jmethodID on_result;
};

void regist_cb(ChiakiRegistEvent *event, void *user)
{
	auto *regist = static_cast<Regist *>(user);
	ScopedEnv scoped;
	JNIEnv *env = scoped.env;
	if(!env)
		return;

	if(event->type != CHIAKI_REGIST_EVENT_TYPE_FINISHED_SUCCESS || !event->registered_host)
	{
		jint status = event->type == CHIAKI_REGIST_EVENT_TYPE_FINISHED_CANCELED ? 2 : 1;
		env->CallVoidMethod(regist->listener, regist->on_result, status, nullptr, nullptr, nullptr, nullptr);
		return;
	}

	ChiakiRegisteredHost *host = event->registered_host;
	char nickname[sizeof(host->server_nickname) + 1] = {};
	memcpy(nickname, host->server_nickname, sizeof(host->server_nickname));
	jstring nickname_java = utf8_string(env, nickname);
	jbyteArray mac = to_byte_array(env, host->server_mac, sizeof(host->server_mac));
	jbyteArray regist_key = to_byte_array(env, host->rp_regist_key, sizeof(host->rp_regist_key));
	jbyteArray rp_key = to_byte_array(env, host->rp_key, sizeof(host->rp_key));
	env->CallVoidMethod(regist->listener, regist->on_result, 0, nickname_java, mac, regist_key, rp_key);
}

// ---------------------------------------------------------------------------------------------
// Session

struct Session
{
	ChiakiSession session;
	ChiakiLog log;
	AndroidChiakiVideoDecoder video;
	AndroidChiakiAudioDecoder audio;
	void *audio_output;
	jobject listener;
	jmethodID on_connected;
	jmethodID on_login_pin_request;
	jmethodID on_quit;
	jmethodID on_rumble;
	jmethodID on_trigger_effects;
	jmethodID on_pad_light;
	jmethodID on_pad_intensity;
	jmethodID on_motion_reset;
	jmethodID on_haptics;

	// What the buttons and sticks last were, and where the controller's own motion sensors point.
	// The two arrive on different threads and leave for the console as one state.
	std::mutex controller_mutex;
	ChiakiControllerState controller = {};
	ChiakiOrientationTracker orientation = {};
	ChiakiAccelNewZero accel_zero = {};
	float accel_last[3] = {0.0f, 0.0f, 0.0f};
	bool motion_active = false;
	std::atomic<bool> forward_haptics{false};

	// The player's voice. The encoder (and the sender inside it, which points into the library's
	// session) exists from sessionMicPrepare until the session is freed; mic_mutex keeps a late
	// write from the capture thread away from that teardown. Nothing here is touched unless the
	// player turned the microphone on, and nothing is sent until they open it.
	std::mutex mic_mutex;
	ChiakiOpusEncoder mic_encoder;
	bool mic_prepared = false;
	bool mic_closed = false; // set when the session starts to end; writes are dropped from then on
	bool mic_connected = false; // the console was told once that a microphone will send
	std::atomic<bool> stream_connected{false};

	// Until the library's own session exists, only the decoders and the listener may be touched.
	// A console on the same network gets it at once; one reached through PSN only after the way
	// through both routers has been opened, which takes a while and can fail.
	std::atomic<bool> ready{false};
	ChiakiConnectInfo info = {};
	std::string host;
	std::string psn_token;
	uint8_t console_duid[32] = {};
	std::mutex psn_mutex;
	ChiakiHolepunchSession holepunch = nullptr; // ours until the library's session takes it over
	bool psn_cancelled = false;

	// Counted on the stream thread, read by the UI for diagnostics.
	std::atomic<int64_t> video_frames{0};
	std::atomic<int64_t> video_frames_lost{0};
	std::atomic<int64_t> video_frames_recovered{0};
	std::atomic<int64_t> video_bytes{0};

	// Haptics state, touched only by the stream thread.
	int haptic_left = 0;
	int haptic_right = 0;
	int haptic_frames_since_sent = 0;
	bool trigger_effects_logged = false;
};

// The console says when it stops streaming the picture because it is showing something that may not be
// streamed, and when it starts again. The library calls this without checking that anyone listens,
// so a callback must always be set.
// For now it is only written down: the console already shows its own notice in the picture.
static void cant_display_cb(void *user, bool cant_display)
{
	auto session = static_cast<Session *>(user);
	CHIAKI_LOGI(&session->log, "Console says the picture %s", cant_display ? "can't be shown now" : "can be shown again");
}

bool count_video_sample(uint8_t *buf, size_t buf_size, int32_t frames_lost, bool frame_recovered, void *user)
{
	auto *session = static_cast<Session *>(user);
	session->video_frames++;
	session->video_bytes += static_cast<int64_t>(buf_size);
	if(frames_lost > 0)
		session->video_frames_lost += frames_lost;
	if(frame_recovered)
		session->video_frames_recovered++;
	return android_chiaki_video_decoder_video_sample(buf, buf_size, frames_lost, frame_recovered, &session->video);
}

// Haptics arrive as a low-rate stereo waveform (16-bit samples, left and right actuator). A gamepad
// reached through Android only has two rumble motors, so each short frame is reduced to how strong
// it is and sent as rumble: not the fine texture of the real thing, but the hits and rumbles are there.
void haptics_frame_cb(uint8_t *buf, size_t buf_size, void *user)
{
	auto *session = static_cast<Session *>(user);
	size_t frames = buf_size / 4;
	if(frames == 0)
		return;
	if(session->forward_haptics.load())
	{
		// The controller's own actuators can play the waveform as it is.
		ScopedEnv scoped;
		if(!scoped.env)
			return;
		jbyteArray pcm = scoped.env->NewByteArray(static_cast<jsize>(frames * 4));
		if(pcm)
		{
			scoped.env->SetByteArrayRegion(pcm, 0, static_cast<jsize>(frames * 4), reinterpret_cast<const jbyte *>(buf));
			scoped.env->CallVoidMethod(session->listener, session->on_haptics, pcm);
			scoped.env->DeleteLocalRef(pcm);
		}
		if(scoped.env->ExceptionCheck())
			scoped.env->ExceptionClear();
		return;
	}
	int64_t sum_left = 0, sum_right = 0;
	for(size_t i = 0; i < frames; i++)
	{
		int16_t left, right;
		memcpy(&left, buf + i * 4, 2);
		memcpy(&right, buf + i * 4 + 2, 2);
		sum_left += left < 0 ? -left : left;
		sum_right += right < 0 ? -right : right;
	}
	auto strength = [frames](int64_t sum) {
		double level = static_cast<double>(sum) / static_cast<double>(frames) / 32768.0 * 4.0;
		int value = static_cast<int>(level * 255.0);
		return value > 255 ? 255 : (value < 6 ? 0 : value);
	};
	int left = strength(sum_left);
	int right = strength(sum_right);

	// Send changes only, and no more often than a Bluetooth controller can follow.
	session->haptic_frames_since_sent++;
	bool stopped = left == 0 && right == 0 && (session->haptic_left != 0 || session->haptic_right != 0);
	int change = std::abs(left - session->haptic_left) + std::abs(right - session->haptic_right);
	// The console never says an effect is over, the waveform just ends. So a rumble that goes on is
	// repeated a few times a second, and whoever plays it stops when the repeats do.
	bool renew = (left != 0 || right != 0) && session->haptic_frames_since_sent >= 12;
	if(!stopped && !renew && (change < 24 || session->haptic_frames_since_sent < 4))
		return;
	session->haptic_left = left;
	session->haptic_right = right;
	session->haptic_frames_since_sent = 0;

	ScopedEnv scoped;
	if(!scoped.env)
		return;
	scoped.env->CallVoidMethod(session->listener, session->on_rumble, static_cast<jint>(left), static_cast<jint>(right));
	if(scoped.env->ExceptionCheck())
		scoped.env->ExceptionClear();
}

// The library asks the system for a receive buffer of 100 KB, which a single large frame overflows:
// packets are dropped inside the headset, the frame cannot be rebuilt, the console is asked for a
// key frame, and the key frame is larger still. A bigger buffer breaks that loop. The video is also
// marked as such, so a Wi-Fi router that sorts traffic by class sends it ahead of bulk data.
void tune_stream_socket(Session *session)
{
	chiaki_socket_t sock = session->session.stream_connection.takion.sock;
	if(CHIAKI_SOCKET_IS_INVALID(sock))
		return;
	int size = 1 << 20;
	if(setsockopt(sock, SOL_SOCKET, SO_RCVBUF, &size, sizeof(size)) != 0)
		CHIAKI_LOGW(&session->log, "Could not enlarge the stream's receive buffer");
	int granted = 0;
	socklen_t length = sizeof(granted);
	if(getsockopt(sock, SOL_SOCKET, SO_RCVBUF, &granted, &length) == 0)
		CHIAKI_LOGI(&session->log, "Stream receive buffer: %d bytes", granted);
	int tos = 34 << 2; // AF41, interactive video
	setsockopt(sock, IPPROTO_IP, IP_TOS, &tos, sizeof(tos));
}

void session_event_cb(ChiakiEvent *event, void *user)
{
	auto *session = static_cast<Session *>(user);
	ScopedEnv scoped;
	JNIEnv *env = scoped.env;
	if(!env)
		return;

	switch(event->type)
	{
		case CHIAKI_EVENT_CONNECTED:
			session->stream_connected.store(true);
			tune_stream_socket(session);
			env->CallVoidMethod(session->listener, session->on_connected);
			break;
		case CHIAKI_EVENT_LOGIN_PIN_REQUEST:
			env->CallVoidMethod(session->listener, session->on_login_pin_request,
					static_cast<jboolean>(event->login_pin_request.pin_incorrect));
			break;
		case CHIAKI_EVENT_QUIT:
		{
			{
				// The stream is gone: nothing more may be written for this session.
				std::lock_guard<std::mutex> lock(session->mic_mutex);
				session->mic_closed = true;
			}
			jstring name = utf8_string(env, chiaki_quit_reason_string(event->quit.reason));
			jstring detail = utf8_string(env, event->quit.reason_str);
			env->CallVoidMethod(session->listener, session->on_quit,
					static_cast<jint>(event->quit.reason),
					static_cast<jboolean>(chiaki_quit_reason_is_error(event->quit.reason)),
					name, detail);
			break;
		}
		case CHIAKI_EVENT_RUMBLE:
			env->CallVoidMethod(session->listener, session->on_rumble,
					static_cast<jint>(event->rumble.left), static_cast<jint>(event->rumble.right));
			break;
		case CHIAKI_EVENT_TRIGGER_EFFECTS:
		{
			// In the order the controller wants them: right trigger first, a mode and ten parameters each.
			jbyte effects[22];
			effects[0] = static_cast<jbyte>(event->trigger_effects.type_right);
			memcpy(effects + 1, event->trigger_effects.right, 10);
			effects[11] = static_cast<jbyte>(event->trigger_effects.type_left);
			memcpy(effects + 12, event->trigger_effects.left, 10);
			jbyteArray array = env->NewByteArray(22);
			if(array)
			{
				env->SetByteArrayRegion(array, 0, 22, effects);
				env->CallVoidMethod(session->listener, session->on_trigger_effects, array);
				env->DeleteLocalRef(array);
			}
			break;
		}
		case CHIAKI_EVENT_LED_COLOR:
			env->CallVoidMethod(session->listener, session->on_pad_light, static_cast<jint>(0),
					static_cast<jint>((event->led_state[0] << 16) | (event->led_state[1] << 8) | event->led_state[2]));
			break;
		case CHIAKI_EVENT_PLAYER_INDEX:
			env->CallVoidMethod(session->listener, session->on_pad_light, static_cast<jint>(1),
					static_cast<jint>(event->player_index & 0x0F));
			break;
		case CHIAKI_EVENT_HAPTIC_INTENSITY:
			env->CallVoidMethod(session->listener, session->on_pad_intensity, static_cast<jint>(0),
					static_cast<jint>(event->intensity));
			break;
		case CHIAKI_EVENT_TRIGGER_INTENSITY:
			env->CallVoidMethod(session->listener, session->on_pad_intensity, static_cast<jint>(1),
					static_cast<jint>(event->intensity));
			break;
		case CHIAKI_EVENT_MOTION_RESET:
		{
			// The game asks for "level" to mean however the controller is being held right now.
			std::lock_guard<std::mutex> lock(session->controller_mutex);
			chiaki_accel_new_zero_set_active(&session->accel_zero, session->accel_last[0], session->accel_last[1],
					session->accel_last[2], false);
			chiaki_orientation_tracker_init(&session->orientation);
			env->CallVoidMethod(session->listener, session->on_motion_reset);
			break;
		}
		default:
			break;
	}
}

} // namespace

extern "C" {

JNIEnv *attach_thread_jni()
{
	JNIEnv *env = nullptr;
	if(global_vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK)
		return env;
	if(global_vm->AttachCurrentThread(&env, nullptr) == JNI_OK)
		return env;
	return nullptr;
}

jobject jnistr_from_ascii(JNIEnv *env, const char *str)
{
	return utf8_string(env, str);
}

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *)
{
	global_vm = vm;
	android_chiaki_file_log_init(&g_log, CHIAKI_LOG_ALL & ~CHIAKI_LOG_VERBOSE, nullptr);
	ChiakiErrorCode err = chiaki_lib_init();
	CHIAKI_LOGI(&g_log, "libchiaki init: %s", chiaki_error_string(err));
	return JNI_VERSION_1_6;
}

// Random device id that PSN ties to this client; sent with the login URL.
JNIEXPORT jstring JNICALL NATIVE(generateDuid)(JNIEnv *env, jclass)
{
	char duid[CHIAKI_DUID_STR_SIZE] = {};
	size_t size = sizeof(duid);
	if(chiaki_holepunch_generate_client_device_uid(duid, &size) != CHIAKI_ERR_SUCCESS)
		return nullptr;
	return env->NewStringUTF(duid);
}

// --- Discovery ---

JNIEXPORT jlong JNICALL NATIVE(discoveryStart)(JNIEnv *env, jclass, jstring subnet_broadcast, jobjectArray known_hosts, jobject listener)
{
	auto *discovery = new Discovery();

	sockaddr_in send_addr = {};
	send_addr.sin_family = AF_INET;
	send_addr.sin_addr.s_addr = htonl(INADDR_BROADCAST);

	// Some routers drop 255.255.255.255, so the subnet broadcast address is pinged as well.
	sockaddr_storage extra = {};
	size_t extra_count = 0;
	std::string subnet = to_std_string(env, subnet_broadcast);
	if(!subnet.empty())
	{
		auto *extra_in = reinterpret_cast<sockaddr_in *>(&extra);
		extra_in->sin_family = AF_INET;
		if(inet_pton(AF_INET, subnet.c_str(), &extra_in->sin_addr) == 1)
			extra_count = 1;
	}

	ChiakiDiscoveryServiceOptions options = {};
	options.hosts_max = 16;
	// A console is dropped from the list after this many pings without an answer (half a second each).
	options.host_drop_pings = 6;
	options.ping_ms = 500;
	options.ping_initial_ms = 50;
	options.send_addr = reinterpret_cast<sockaddr_storage *>(&send_addr);
	options.send_addr_size = sizeof(send_addr);
	options.broadcast_addrs = extra_count ? &extra : nullptr;
	options.broadcast_num = extra_count;
	options.cb = discovery_cb;
	options.cb_user = discovery;

	discovery->listener = env->NewGlobalRef(listener);
	jclass listener_class = env->GetObjectClass(listener);
	discovery->on_hosts = env->GetMethodID(listener_class, "onHosts", "([Ljava/lang/String;)V");

	ChiakiErrorCode err = chiaki_discovery_service_init(&discovery->service, &options, &g_log);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(&g_log, "Discovery failed to start: %s", chiaki_error_string(err));
		env->DeleteGlobalRef(discovery->listener);
		delete discovery;
		return 0;
	}

	if(known_hosts)
	{
		jsize count = env->GetArrayLength(known_hosts);
		for(jsize i = 0; i < count; i++)
		{
			auto host = static_cast<jstring>(env->GetObjectArrayElement(known_hosts, i));
			discovery_remember_host(discovery, to_std_string(env, host).c_str());
			if(host)
				env->DeleteLocalRef(host);
		}
	}
	discovery->direct_thread = std::thread(discovery_direct_pings, discovery);
	return reinterpret_cast<jlong>(discovery);
}

JNIEXPORT void JNICALL NATIVE(discoveryStop)(JNIEnv *env, jclass, jlong ptr)
{
	auto *discovery = reinterpret_cast<Discovery *>(ptr);
	if(!discovery)
		return;
	{
		std::lock_guard<std::mutex> lock(discovery->direct_mutex);
		discovery->direct_stop = true;
	}
	discovery->direct_cond.notify_all();
	if(discovery->direct_thread.joinable())
		discovery->direct_thread.join();
	chiaki_discovery_service_fini(&discovery->service);
	env->DeleteGlobalRef(discovery->listener);
	delete discovery;
}

JNIEXPORT jboolean JNICALL NATIVE(wakeup)(JNIEnv *env, jclass, jlong discovery_ptr, jstring host, jlong credential, jboolean ps5)
{
	auto *discovery = reinterpret_cast<Discovery *>(discovery_ptr);
	std::string host_str = to_std_string(env, host);
	ChiakiErrorCode err = chiaki_discovery_wakeup(&g_log,
			discovery ? &discovery->service.discovery : nullptr,
			host_str.c_str(), static_cast<uint64_t>(credential), ps5);
	return err == CHIAKI_ERR_SUCCESS;
}

// --- Registration ---

JNIEXPORT jlong JNICALL NATIVE(registStart)(JNIEnv *env, jclass, jstring host, jboolean broadcast, jbyteArray account_id, jint pin, jobject listener)
{
	std::string host_str = to_std_string(env, host);

	ChiakiRegistInfo info = {};
	info.target = CHIAKI_TARGET_PS5_1;
	info.host = host_str.c_str(); // copied by chiaki_regist_start
	info.broadcast = broadcast;
	info.pin = static_cast<uint32_t>(pin);
	if(!copy_exact(env, account_id, info.psn_account_id, sizeof(info.psn_account_id)))
	{
		CHIAKI_LOGE(&g_log, "Regist: account id must be %d bytes", CHIAKI_PSN_ACCOUNT_ID_SIZE);
		return 0;
	}

	auto *regist = new Regist();
	regist->listener = env->NewGlobalRef(listener);
	jclass listener_class = env->GetObjectClass(listener);
	regist->on_result = env->GetMethodID(listener_class, "onRegistResult", "(ILjava/lang/String;[B[B[B)V");

	ChiakiErrorCode err = chiaki_regist_start(&regist->regist, &g_log, &info, regist_cb, regist);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(&g_log, "Regist failed to start: %s", chiaki_error_string(err));
		env->DeleteGlobalRef(regist->listener);
		delete regist;
		return 0;
	}
	return reinterpret_cast<jlong>(regist);
}

// Stops (if still running), joins the worker and frees. Must not be called from onRegistResult.
JNIEXPORT void JNICALL NATIVE(registFree)(JNIEnv *env, jclass, jlong ptr)
{
	auto *regist = reinterpret_cast<Regist *>(ptr);
	if(!regist)
		return;
	chiaki_regist_stop(&regist->regist);
	chiaki_regist_fini(&regist->regist);
	env->DeleteGlobalRef(regist->listener);
	delete regist;
}

JNIEXPORT void JNICALL NATIVE(setLogDirectory)(JNIEnv *env, jclass, jstring path)
{
	g_log_directory = to_std_string(env, path);
}

// --- Session ---

// Everything a session needs except the library's own part: decoders, log, listener, video settings.
static Session *new_session(JNIEnv *env, jint resolution_preset, jint fps, jint bitrate_kbps, jint codec, jobject listener)
{
	auto *session = new Session();
	ChiakiConnectInfo &info = session->info;
	info.ps5 = true;
	chiaki_connect_video_profile_preset(&info.video_profile,
			static_cast<ChiakiVideoResolutionPreset>(resolution_preset),
			static_cast<ChiakiVideoFPSPreset>(fps));
	if(bitrate_kbps > 0)
		info.video_profile.bitrate = static_cast<unsigned int>(bitrate_kbps);
	info.video_profile.codec = static_cast<ChiakiCodec>(codec);
	info.video_profile_auto_downgrade = true;
	info.enable_idr_on_fec_failure = true;
	// Left at zero, the loss reported to the console is always "none" and it never eases off.
	info.packet_loss_max = 0.05;
	// As a DualSense the console sends haptics, which PS5 games use instead of the old rumble commands.
	info.enable_dualsense = true;

	chiaki_controller_state_set_idle(&session->controller);
	chiaki_orientation_tracker_init(&session->orientation);
	chiaki_accel_new_zero_set_inactive(&session->accel_zero, false);
	// Kept on the headset for an error report the player may choose to send; each session replaces it.
	std::string log_file = g_log_directory.empty() ? "" : g_log_directory + "/session.log";
	android_chiaki_file_log_init(&session->log, CHIAKI_LOG_ALL & ~(CHIAKI_LOG_VERBOSE | CHIAKI_LOG_DEBUG),
			log_file.empty() ? nullptr : log_file.c_str());

	ChiakiErrorCode err = android_chiaki_video_decoder_init(&session->video, &session->log,
			static_cast<int32_t>(info.video_profile.width), static_cast<int32_t>(info.video_profile.height),
			info.video_profile.codec);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		android_chiaki_file_log_fini(&session->log);
		delete session;
		return nullptr;
	}
	err = android_chiaki_audio_decoder_init(&session->audio, &session->log);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		android_chiaki_video_decoder_fini(&session->video);
		android_chiaki_file_log_fini(&session->log);
		delete session;
		return nullptr;
	}
	session->audio_output = android_chiaki_audio_output_new(&session->log);
	android_chiaki_audio_decoder_set_cb(&session->audio, android_chiaki_audio_output_settings,
			android_chiaki_audio_output_frame, session->audio_output);

	session->listener = env->NewGlobalRef(listener);
	jclass listener_class = env->GetObjectClass(listener);
	session->on_connected = env->GetMethodID(listener_class, "onConnected", "()V");
	session->on_login_pin_request = env->GetMethodID(listener_class, "onLoginPinRequest", "(Z)V");
	session->on_quit = env->GetMethodID(listener_class, "onQuit", "(IZLjava/lang/String;Ljava/lang/String;)V");
	session->on_rumble = env->GetMethodID(listener_class, "onRumble", "(II)V");
	session->on_trigger_effects = env->GetMethodID(listener_class, "onTriggerEffects", "([B)V");
	session->on_pad_light = env->GetMethodID(listener_class, "onPadLight", "(II)V");
	session->on_pad_intensity = env->GetMethodID(listener_class, "onPadIntensity", "(II)V");
	session->on_motion_reset = env->GetMethodID(listener_class, "onMotionReset", "()V");
	session->on_haptics = env->GetMethodID(listener_class, "onHaptics", "([B)V");
	return session;
}

// Frees what new_session made. The library's session, if any, must be gone already.
static void delete_session(JNIEnv *env, Session *session)
{
	android_chiaki_video_decoder_fini(&session->video);
	android_chiaki_audio_decoder_fini(&session->audio);
	android_chiaki_audio_output_free(session->audio_output);
	android_chiaki_file_log_fini(&session->log);
	env->DeleteGlobalRef(session->listener);
	delete session;
}

// Creates the library's session from session->info and wires it to the decoders and the listener.
static ChiakiErrorCode init_library_session(Session *session)
{
	session->info.host = session->host.c_str(); // copied by chiaki_session_init
	ChiakiErrorCode err = chiaki_session_init(&session->session, &session->info, &session->log);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(&g_log, "Session failed to init: %s", chiaki_error_string(err));
		return err;
	}
	chiaki_session_set_event_cb(&session->session, session_event_cb, session);
	chiaki_session_set_video_sample_cb(&session->session, count_video_sample, session);

	ChiakiAudioSink audio_sink;
	android_chiaki_audio_decoder_get_sink(&session->audio, &audio_sink);
	chiaki_session_set_audio_sink(&session->session, &audio_sink);

	ChiakiAudioSink haptics_sink = {};
	haptics_sink.user = session;
	haptics_sink.frame_cb = haptics_frame_cb;
	chiaki_session_set_haptics_sink(&session->session, &haptics_sink);

	ChiakiCtrlDisplaySink display_sink = {};
	display_sink.user = session;
	display_sink.cantdisplay_cb = cant_display_cb;
	chiaki_session_ctrl_set_display_sink(&session->session, &display_sink);
	session->ready.store(true);
	return CHIAKI_ERR_SUCCESS;
}

JNIEXPORT jlong JNICALL NATIVE(sessionCreate)(JNIEnv *env, jclass, jstring host, jbyteArray regist_key, jbyteArray morning,
		jint resolution_preset, jint fps, jint bitrate_kbps, jint codec, jobject listener)
{
	Session *session = new_session(env, resolution_preset, fps, bitrate_kbps, codec, listener);
	if(!session)
		return 0;
	session->host = to_std_string(env, host);
	if(!copy_exact(env, regist_key, session->info.regist_key, sizeof(session->info.regist_key))
		|| !copy_exact(env, morning, session->info.morning, sizeof(session->info.morning)))
	{
		CHIAKI_LOGE(&g_log, "Session: registration keys have the wrong length");
		delete_session(env, session);
		return 0;
	}
	if(init_library_session(session) != CHIAKI_ERR_SUCCESS)
	{
		delete_session(env, session);
		return 0;
	}
	return reinterpret_cast<jlong>(session);
}

// --- Consoles reached through PSN, from outside the home network ---

// {"ok"} followed by one "duid in hex \t name \t 1 if Remote Play is enabled" per console of the
// account, or {"error", reason}. Blocks while it asks Sony's servers.
JNIEXPORT jobjectArray JNICALL NATIVE(psnListDevices)(JNIEnv *env, jclass, jstring token)
{
	std::string token_str = to_std_string(env, token);
	ChiakiHolepunchDeviceInfo *devices = nullptr;
	size_t count = 0;
	ChiakiErrorCode err = chiaki_holepunch_list_devices(token_str.c_str(), CHIAKI_HOLEPUNCH_CONSOLE_TYPE_PS5, &devices, &count, &g_log);

	jclass string_class = env->FindClass("java/lang/String");
	if(err != CHIAKI_ERR_SUCCESS)
	{
		jobjectArray result = env->NewObjectArray(2, string_class, nullptr);
		env->SetObjectArrayElement(result, 0, utf8_string(env, "error"));
		env->SetObjectArrayElement(result, 1, utf8_string(env, chiaki_error_string(err)));
		return result;
	}
	jobjectArray result = env->NewObjectArray(static_cast<jsize>(count + 1), string_class, nullptr);
	env->SetObjectArrayElement(result, 0, utf8_string(env, "ok"));
	for(size_t i = 0; i < count; i++)
	{
		std::string line;
		static const char *digits = "0123456789abcdef";
		for(uint8_t byte : devices[i].device_uid)
		{
			line += digits[byte >> 4];
			line += digits[byte & 0x0f];
		}
		line += '\t';
		line.append(devices[i].device_name, strnlen(devices[i].device_name, sizeof(devices[i].device_name)));
		line += devices[i].remoteplay_enabled ? "\t1" : "\t0";
		jstring text = utf8_string(env, line.c_str());
		env->SetObjectArrayElement(result, static_cast<jsize>(i + 1), text);
		env->DeleteLocalRef(text);
	}
	if(devices)
		chiaki_holepunch_free_device_list(&devices);
	return result;
}

// A session for a console known only by its id on the account. Nothing is contacted yet.
JNIEXPORT jlong JNICALL NATIVE(psnSessionCreate)(JNIEnv *env, jclass, jstring console_duid, jstring token,
		jbyteArray account_id, jint resolution_preset, jint fps, jint bitrate_kbps, jint codec, jobject listener)
{
	std::string duid = to_std_string(env, console_duid);
	if(duid.size() != 64)
		return 0;
	Session *session = new_session(env, resolution_preset, fps, bitrate_kbps, codec, listener);
	if(!session)
		return 0;
	for(size_t i = 0; i < 32; i++)
		session->console_duid[i] = static_cast<uint8_t>(strtoul(duid.substr(i * 2, 2).c_str(), nullptr, 16));
	session->psn_token = to_std_string(env, token);
	if(!copy_exact(env, account_id, session->info.psn_account_id, sizeof(session->info.psn_account_id)))
	{
		delete_session(env, session);
		return 0;
	}
	return reinterpret_cast<jlong>(session);
}

// Opens the way to the console through both routers and creates the library's session on top of it.
// Blocks, often for many seconds. Returns "" when it worked, or what failed.
JNIEXPORT jstring JNICALL NATIVE(psnConnect)(JNIEnv *env, jclass, jlong ptr)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(!session || session->ready.load())
		return utf8_string(env, "no session");

	ChiakiHolepunchSession holepunch = chiaki_holepunch_session_init(session->psn_token.c_str(), &session->log);
	if(!holepunch)
		return utf8_string(env, "could not start");
	{
		std::lock_guard<std::mutex> lock(session->psn_mutex);
		if(session->psn_cancelled)
		{
			chiaki_holepunch_session_fini(holepunch);
			return utf8_string(env, "cancelled");
		}
		session->holepunch = holepunch;
	}

	const char *step = "router discovery";
	// A router that will not open a port on request is common, and not a reason to stop.
	chiaki_holepunch_upnp_discover(holepunch);
	step = "session with PSN";
	ChiakiErrorCode err = chiaki_holepunch_session_create(holepunch);
	if(err == CHIAKI_ERR_SUCCESS)
	{
		step = "offer";
		err = holepunch_session_create_offer(holepunch);
	}
	if(err == CHIAKI_ERR_SUCCESS)
	{
		step = "console did not answer";
		err = chiaki_holepunch_session_start(holepunch, session->console_duid, CHIAKI_HOLEPUNCH_CONSOLE_TYPE_PS5);
	}
	if(err == CHIAKI_ERR_SUCCESS)
	{
		step = "no direct route between the two networks";
		err = chiaki_holepunch_session_punch_hole(holepunch, CHIAKI_HOLEPUNCH_PORT_TYPE_CTRL);
	}

	std::lock_guard<std::mutex> lock(session->psn_mutex);
	if(err == CHIAKI_ERR_SUCCESS && !session->psn_cancelled)
	{
		session->info.holepunch_session = holepunch;
		err = init_library_session(session);
		step = "session";
		if(err == CHIAKI_ERR_SUCCESS)
		{
			session->holepunch = nullptr; // the library's session frees it from here on
			return utf8_string(env, "");
		}
	}
	session->holepunch = nullptr;
	chiaki_holepunch_session_fini(holepunch);
	std::string reason = session->psn_cancelled ? "cancelled" : std::string(step) + " (" + chiaki_error_string(err) + ")";
	CHIAKI_LOGE(&session->log, "PSN connection failed: %s", reason.c_str());
	return utf8_string(env, reason.c_str());
}

// Makes a psnConnect in progress give up. The caller still waits for it to return before freeing.
JNIEXPORT void JNICALL NATIVE(psnCancel)(JNIEnv *, jclass, jlong ptr)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(!session)
		return;
	std::lock_guard<std::mutex> lock(session->psn_mutex);
	session->psn_cancelled = true;
	if(session->holepunch)
		chiaki_holepunch_main_thread_cancel(session->holepunch, true);
}

JNIEXPORT jboolean JNICALL NATIVE(sessionStart)(JNIEnv *, jclass, jlong ptr)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	return session && session->ready.load() && chiaki_session_start(&session->session) == CHIAKI_ERR_SUCCESS;
}

JNIEXPORT void JNICALL NATIVE(sessionStop)(JNIEnv *, jclass, jlong ptr)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(session)
	{
		std::lock_guard<std::mutex> lock(session->mic_mutex);
		session->mic_closed = true;
	}
	if(session && session->ready.load())
		chiaki_session_stop(&session->session);
}

// Asks the console to go to rest mode. The command is queued for the control thread, which sends
// everything queued before it honours a stop, so ending the session right after is safe (the
// reference client does exactly that). Returns false if the command could not be queued.
JNIEXPORT jboolean JNICALL NATIVE(sessionGotoBed)(JNIEnv *, jclass, jlong ptr)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	return session && session->ready.load() && chiaki_session_goto_bed(&session->session) == CHIAKI_ERR_SUCCESS;
}

// --- Microphone, following chiaki-ng's gui/src/streamsession.cpp ---
//
// The reference builds a stereo, 16-bit, 48 kHz header with 480-sample frames (10 ms) as soon as the
// session exists, before connecting, and calls connect_microphone once, only after the session is up.
// It then toggles with the state the microphone is in BEFORE the flip: toggle(true) unmutes.
const uint32_t MIC_RATE = 48000;
const uint32_t MIC_FRAME_SAMPLES = 480;
const uint8_t MIC_CHANNELS = 2;

// Builds the encoder. Returns the channel count the caller must send, or 0 if there is no encoder.
JNIEXPORT jint JNICALL NATIVE(sessionMicPrepare)(JNIEnv *, jclass, jlong ptr)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(!session || !session->ready.load())
		return 0;
	std::lock_guard<std::mutex> lock(session->mic_mutex);
	if(session->mic_closed)
		return 0;
	if(session->mic_prepared)
		return MIC_CHANNELS;
	chiaki_opus_encoder_init(&session->mic_encoder, &session->log);
	ChiakiAudioHeader header;
	chiaki_audio_header_set(&header, MIC_CHANNELS, 16, MIC_RATE, MIC_FRAME_SAMPLES);
	chiaki_opus_encoder_header(&header, &session->mic_encoder, &session->session);
	session->mic_prepared = true; // fini is safe on a half-built encoder, and must run either way
	if(!session->mic_encoder.opus_encoder || !session->mic_encoder.audio_sender)
		return 0;
	return MIC_CHANNELS;
}

// Tells the console, once, that a microphone is coming. Only after the session connected.
JNIEXPORT jboolean JNICALL NATIVE(sessionMicConnect)(JNIEnv *, jclass, jlong ptr)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(!session || !session->ready.load() || !session->stream_connected.load())
		return false;
	std::lock_guard<std::mutex> lock(session->mic_mutex);
	if(!session->mic_prepared || session->mic_closed || !session->mic_encoder.opus_encoder)
		return false;
	if(session->mic_connected)
		return true;
	if(chiaki_session_connect_microphone(&session->session) != CHIAKI_ERR_SUCCESS)
		return false;
	session->mic_connected = true;
	return true;
}

// Opens or silences the microphone on the console's side. The library's argument is the state the
// microphone is in before the change, so unmuting passes true.
JNIEXPORT jboolean JNICALL NATIVE(sessionMicSetMuted)(JNIEnv *, jclass, jlong ptr, jboolean muted)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(!session || !session->ready.load())
		return false;
	std::lock_guard<std::mutex> lock(session->mic_mutex);
	if(!session->mic_connected || session->mic_closed)
		return false;
	return chiaki_session_toggle_microphone(&session->session, !muted) == CHIAKI_ERR_SUCCESS;
}

// One block of exactly 480 samples per channel, 16-bit, in the order the header declared.
JNIEXPORT void JNICALL NATIVE(sessionMicWrite)(JNIEnv *env, jclass, jlong ptr, jobject buffer)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(!session || !buffer)
		return;
	auto *pcm = static_cast<int16_t *>(env->GetDirectBufferAddress(buffer));
	if(!pcm || env->GetDirectBufferCapacity(buffer) != static_cast<jlong>(MIC_FRAME_SAMPLES * MIC_CHANNELS * sizeof(int16_t)))
		return;
	std::lock_guard<std::mutex> lock(session->mic_mutex);
	if(!session->mic_prepared || !session->mic_connected || session->mic_closed)
		return;
	// The sender writes to the stream connection's takion, which dies when the console or the network
	// ends the stream, before any event reaches this side; writing then locks a destroyed mutex and
	// Android aborts the process. The library clears feedback_sender_active, under this mutex, before
	// it closes the takion (the guard it uses for the controller state), so the same guard serves here.
	ChiakiStreamConnection *stream = &session->session.stream_connection;
	if(chiaki_mutex_lock(&stream->feedback_sender_mutex) != CHIAKI_ERR_SUCCESS)
		return;
	if(stream->feedback_sender_active)
		chiaki_opus_encoder_frame(pcm, &session->mic_encoder);
	chiaki_mutex_unlock(&stream->feedback_sender_mutex);
}

// Stops, joins and frees. Must not be called from a session listener callback.
JNIEXPORT void JNICALL NATIVE(sessionFree)(JNIEnv *env, jclass, jlong ptr)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(!session)
		return;
	{
		std::lock_guard<std::mutex> lock(session->mic_mutex);
		session->mic_closed = true;
	}
	if(session->ready.load())
	{
		chiaki_session_stop(&session->session);
		chiaki_session_join(&session->session);
		// The encoder's sender points into the library's session, so it goes first.
		{
			std::lock_guard<std::mutex> lock(session->mic_mutex);
			if(session->mic_prepared)
				chiaki_opus_encoder_fini(&session->mic_encoder);
			session->mic_prepared = false;
		}
		chiaki_session_fini(&session->session);
	}
	delete_session(env, session);
}

JNIEXPORT void JNICALL NATIVE(sessionSetSurface)(JNIEnv *env, jclass, jlong ptr, jobject surface)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(session)
		android_chiaki_video_decoder_set_surface(&session->video, env, surface);
}

JNIEXPORT void JNICALL NATIVE(sessionSetLoginPin)(JNIEnv *env, jclass, jlong ptr, jstring pin)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(!session || !session->ready.load())
		return;
	std::string pin_str = to_std_string(env, pin);
	chiaki_session_set_login_pin(&session->session, reinterpret_cast<const uint8_t *>(pin_str.data()), pin_str.size());
}

// {measured bitrate in Mbit/s, packet loss 0..1, round trip in ms, frames, frames lost, frames recovered, video bytes}.
// Read without locks: these are plain numbers written by the stream threads, and a stale value is harmless.
JNIEXPORT jdoubleArray JNICALL NATIVE(sessionStats)(JNIEnv *env, jclass, jlong ptr)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	jdoubleArray result = env->NewDoubleArray(7);
	if(!session || !result || !session->ready.load())
		return result;
	const jdouble values[7] = {
		session->session.stream_connection.measured_bitrate,
		session->session.stream_connection.congestion_control.packet_loss,
		static_cast<double>(session->session.rtt_us) / 1000.0,
		static_cast<double>(session->video_frames.load()),
		static_cast<double>(session->video_frames_lost.load()),
		static_cast<double>(session->video_frames_recovered.load()),
		static_cast<double>(session->video_bytes.load()),
	};
	env->SetDoubleArrayRegion(result, 0, 7, values);
	return result;
}

// touches: {id0, x0, y0, id1, x1, y1}, id < 0 means not touching. May be null.
// motion: {gyro xyz, accel xyz, orientation xyzw}. May be null.
JNIEXPORT void JNICALL NATIVE(sessionSetController)(JNIEnv *env, jclass, jlong ptr, jint buttons, jint l2, jint r2,
		jint left_x, jint left_y, jint right_x, jint right_y, jintArray touches, jfloatArray motion)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(!session || !session->ready.load())
		return;

	ChiakiControllerState state;
	chiaki_controller_state_set_idle(&state);
	state.buttons = static_cast<uint32_t>(buttons);
	state.l2_state = static_cast<uint8_t>(l2);
	state.r2_state = static_cast<uint8_t>(r2);
	state.left_x = static_cast<int16_t>(left_x);
	state.left_y = static_cast<int16_t>(left_y);
	state.right_x = static_cast<int16_t>(right_x);
	state.right_y = static_cast<int16_t>(right_y);

	if(touches && env->GetArrayLength(touches) == CHIAKI_CONTROLLER_TOUCHES_MAX * 3)
	{
		jint values[CHIAKI_CONTROLLER_TOUCHES_MAX * 3];
		env->GetIntArrayRegion(touches, 0, CHIAKI_CONTROLLER_TOUCHES_MAX * 3, values);
		for(int i = 0; i < CHIAKI_CONTROLLER_TOUCHES_MAX; i++)
		{
			state.touches[i].id = static_cast<int8_t>(values[i * 3]);
			state.touches[i].x = static_cast<uint16_t>(values[i * 3 + 1]);
			state.touches[i].y = static_cast<uint16_t>(values[i * 3 + 2]);
		}
	}

	(void)motion;
	std::lock_guard<std::mutex> lock(session->controller_mutex);
	session->controller = state;
	if(session->motion_active)
		chiaki_orientation_tracker_apply_to_controller_state(&session->orientation, &session->controller);
	chiaki_session_set_controller_state(&session->session, &session->controller);
}

// One reading of the controller's own gyroscope (rad/s) and accelerometer (g), with its time in
// microseconds. The console wants the orientation too, which is worked out here from the two.
JNIEXPORT void JNICALL NATIVE(sessionSetMotion)(JNIEnv *, jclass, jlong ptr, jfloat gx, jfloat gy, jfloat gz,
		jfloat ax, jfloat ay, jfloat az, jlong time_us, jboolean send)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(!session || !session->ready.load())
		return;
	std::lock_guard<std::mutex> lock(session->controller_mutex);
	session->accel_last[0] = ax;
	session->accel_last[1] = ay;
	session->accel_last[2] = az;
	session->motion_active = true;
	chiaki_orientation_tracker_update(&session->orientation, gx, gy, gz, ax, ay, az, &session->accel_zero, false,
			static_cast<uint32_t>(time_us));
	if(!send)
		return;
	chiaki_orientation_tracker_apply_to_controller_state(&session->orientation, &session->controller);
	chiaki_session_set_controller_state(&session->session, &session->controller);
}

// Stops sending motion, for when the controller with the sensors goes away.
JNIEXPORT void JNICALL NATIVE(sessionClearMotion)(JNIEnv *, jclass, jlong ptr)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(!session || !session->ready.load())
		return;
	std::lock_guard<std::mutex> lock(session->controller_mutex);
	session->motion_active = false;
	chiaki_orientation_tracker_init(&session->orientation);
	session->controller.gyro_x = session->controller.gyro_y = session->controller.gyro_z = 0.0f;
	session->controller.accel_x = session->controller.accel_z = 0.0f;
	session->controller.accel_y = 1.0f;
	session->controller.orient_x = session->controller.orient_y = session->controller.orient_z = 0.0f;
	session->controller.orient_w = 1.0f;
	chiaki_session_set_controller_state(&session->session, &session->controller);
}

// Whether the haptics waveform goes to the app as it is (true) or is reduced to rumble strengths.
JNIEXPORT void JNICALL NATIVE(sessionForwardHaptics)(JNIEnv *, jclass, jlong ptr, jboolean forward)
{
	auto *session = reinterpret_cast<Session *>(ptr);
	if(session)
		session->forward_haptics.store(forward);
}

} // extern "C"
