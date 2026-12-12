// SPDX-License-Identifier: AGPL-3.0-only

#include "ambient_light.h"

#include <GLES2/gl2ext.h>
#include <android/log.h>

#include <algorithm>
#include <cmath>

#define LOG_TAG "FarsofaAmbient"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// One triangle that covers the target; vUv runs from 0 to 1 across it, bottom left to top right.
const char *VERTEX_SHADER = R"(#version 300 es
out vec2 vUv;
void main()
{
	vec2 corner = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
	vUv = corner;
	gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
}
)";

// The video shrunk to a few dozen colours. Each is the average of sixteen samples spread over its
// patch of the picture, mixed with what was there before so that the light follows the picture
// over a few frames rather than jumping with each one.
const char *SHRINK_SHADER = R"(#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uVideo;
uniform sampler2D uBefore;
uniform mat4 uTransform;
uniform vec2 uPatch;  // the size of one output pixel, in vUv
uniform float uKeep;  // how much of the colour before is kept
uniform float uHdr;
in vec2 vUv;
out vec4 oColor;
void main()
{
	vec3 sum = vec3(0.0);
	for(int y = 0; y < 4; y++)
	{
		for(int x = 0; x < 4; x++)
		{
			vec2 at = vUv + (vec2(float(x), float(y)) - 1.5) * 0.25 * uPatch;
			sum += texture(uVideo, (uTransform * vec4(clamp(at, 0.0, 1.0), 0.0, 1.0)).xy).rgb;
		}
	}
	vec3 c = sum / 16.0;
	// The console's video keeps black at 16 and white at 235 out of 255.
	c = clamp((c - 16.0 / 255.0) * (255.0 / 219.0), 0.0, 1.0);
	// An HDR picture stores light on a far steeper curve; this brings its mid tones about where an
	// ordinary picture has them, which is as exact as a glow needs.
	if(uHdr > 0.5)
		c = clamp(pow(c, vec3(1.9)) * 2.6, 0.0, 1.0);
	oColor = vec4(mix(c, texture(uBefore, vUv).rgb, uKeep), 1.0);
}
)";

// The layer itself. In the units of the screen's width: a frame right around the screen, and past
// it the colour of the nearest part of the picture's edge, fading with distance. Colours are
// written already multiplied by how solid they are, which is how the headset blends layers: light
// that mostly adds to what is behind it and hides little of it.
const char *LIGHT_SHADER = R"(#version 300 es
precision highp float;
uniform sampler2D uSmall;
uniform float uMargin;    // how far the layer reaches past the screen, in screen widths
uniform float uTall;      // the screen's height in screen widths
uniform float uLinearise; // 1 when the target stores sRGB and so expects light
uniform float uRoom;      // 1 when the player's room shows behind, 0 in the dark
in vec2 vUv;
out vec4 oColor;
vec3 toLight(vec3 c)
{
	return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(0.04045, c));
}
vec3 fromLight(vec3 c)
{
	return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c));
}
float noise(vec2 p)
{
	return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453);
}
void main()
{
	// Where this pixel is, with the screen spanning 0..1 both ways.
	vec2 spot = vec2(vUv.x * (1.0 + 2.0 * uMargin) - uMargin, (vUv.y * (uTall + 2.0 * uMargin) - uMargin) / uTall);
	vec2 nearest = clamp(spot, 0.0, 1.0);
	vec2 away = vec2(spot.x - nearest.x, (spot.y - nearest.y) * uTall);
	float distance = length(away);

	// The colour of that stretch of the edge: taken a little inside the picture, and averaged along
	// the edge so that one bright object does not throw a beam.
	vec2 inside = mix(nearest, vec2(0.5), 0.14);
	vec2 up = vec2(0.0, 0.09), across = vec2(0.09 * uTall, 0.0);
	vec3 beside = texture(uSmall, inside + up).rgb + texture(uSmall, inside - up).rgb
		+ (texture(uSmall, inside + 2.0 * up).rgb + texture(uSmall, inside - 2.0 * up).rgb) * 0.5;
	vec3 above = texture(uSmall, inside + across).rgb + texture(uSmall, inside - across).rgb
		+ (texture(uSmall, inside + 2.0 * across).rgb + texture(uSmall, inside - 2.0 * across).rgb) * 0.5;
	// Out from a corner the two run into each other, so no line shows where one takes over.
	float sideways = away.x * away.x / (dot(away, away) + 1e-8);
	vec3 colour = toLight((texture(uSmall, inside).rgb * 2.0 + mix(above, beside, sideways)) / 5.0);
	// A little more colour than the picture has: averaged colours come out grey otherwise.
	float grey = dot(colour, vec3(0.2126, 0.7152, 0.0722));
	colour = max(mix(vec3(grey), colour, 1.2), 0.0);

	float fade = exp(-distance / 0.085) * (1.0 - smoothstep(uMargin * 0.55, uMargin, distance));
	// In the dark the light is all there is to see around the screen. Over the room it is a hint:
	// recorded in a lit room at full strength it was a white halo, and hid the furniture under it.
	vec3 light = colour * fade * mix(1.0, 0.3, uRoom);
	float solid = fade * mix(0.2, 0.03, uRoom);

	// The frame, and under the video the same colour, so nothing shows through a seam.
	const float frame = 0.0042;
	float glow = smoothstep(frame, frame + 0.0016, distance);
	vec3 result = mix(vec3(0.0035, 0.0038, 0.0052), light, glow);
	float alpha = mix(1.0, solid, glow);

	// Too little light to show in steps of 1/255 without a grain to break them up.
	result += (noise(gl_FragCoord.xy) - 0.5) * (1.5 / 255.0) * glow * step(0.002, fade);
	result = max(result, 0.0);
	oColor = vec4(uLinearise > 0.5 ? result : fromLight(result), alpha);
}
)";

GLuint compile(GLenum type, const char *source)
{
	GLuint shader = glCreateShader(type);
	glShaderSource(shader, 1, &source, nullptr);
	glCompileShader(shader);
	GLint ok = GL_FALSE;
	glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
	if(!ok)
	{
		char log[512] = {0};
		glGetShaderInfoLog(shader, sizeof(log), nullptr, log);
		LOGE("Shader failed to compile: %s", log);
		glDeleteShader(shader);
		return 0;
	}
	return shader;
}

GLuint link(const char *fragment_source)
{
	GLuint vertex = compile(GL_VERTEX_SHADER, VERTEX_SHADER);
	GLuint fragment = compile(GL_FRAGMENT_SHADER, fragment_source);
	if(!vertex || !fragment)
	{
		glDeleteShader(vertex);
		glDeleteShader(fragment);
		return 0;
	}
	GLuint program = glCreateProgram();
	glAttachShader(program, vertex);
	glAttachShader(program, fragment);
	glLinkProgram(program);
	glDeleteShader(vertex);
	glDeleteShader(fragment);
	GLint ok = GL_FALSE;
	glGetProgramiv(program, GL_LINK_STATUS, &ok);
	if(!ok)
	{
		char log[512] = {0};
		glGetProgramInfoLog(program, sizeof(log), nullptr, log);
		LOGE("Program failed to link: %s", log);
		glDeleteProgram(program);
		return 0;
	}
	return program;
}

} // namespace

bool AmbientLight::Create(XrSession session, float aspect)
{
	aspect_ = aspect > 0.1f ? aspect : 16.0f / 9.0f;
	// Fine enough for the frame to be a clean line a few pixels wide; the light needs far less.
	width_ = 1280;
	height_ = static_cast<int>(std::lround(width_ * (1.0f / aspect_ + 2.0f * MARGIN) / (1.0f + 2.0f * MARGIN)));

	uint32_t count = 0;
	if(XR_FAILED(xrEnumerateSwapchainFormats(session, 0, &count, nullptr)) || count == 0)
		return false;
	std::vector<int64_t> formats(count);
	if(XR_FAILED(xrEnumerateSwapchainFormats(session, count, &count, formats.data())))
		return false;
	for(int64_t wanted : {static_cast<int64_t>(GL_SRGB8_ALPHA8), static_cast<int64_t>(GL_RGBA8)})
	{
		if(std::find(formats.begin(), formats.end(), wanted) != formats.end())
		{
			format_ = static_cast<GLenum>(wanted);
			break;
		}
	}
	if(!format_)
		return false;

	XrSwapchainCreateInfo info = {XR_TYPE_SWAPCHAIN_CREATE_INFO};
	info.usageFlags = XR_SWAPCHAIN_USAGE_SAMPLED_BIT | XR_SWAPCHAIN_USAGE_COLOR_ATTACHMENT_BIT;
	info.format = format_;
	info.sampleCount = 1;
	info.width = static_cast<uint32_t>(width_);
	info.height = static_cast<uint32_t>(height_);
	info.faceCount = 1;
	info.arraySize = 1;
	info.mipCount = 1;
	if(XR_FAILED(xrCreateSwapchain(session, &info, &swapchain_)))
	{
		swapchain_ = XR_NULL_HANDLE;
		return false;
	}
	std::vector<XrSwapchainImageOpenGLESKHR> images;
	if(XR_SUCCEEDED(xrEnumerateSwapchainImages(swapchain_, 0, &count, nullptr)) && count > 0)
	{
		images.assign(count, {XR_TYPE_SWAPCHAIN_IMAGE_OPENGL_ES_KHR});
		if(XR_FAILED(xrEnumerateSwapchainImages(swapchain_, count, &count,
				reinterpret_cast<XrSwapchainImageBaseHeader *>(images.data()))))
			images.clear();
	}
	for(const auto &image : images)
		images_.push_back(image.image);

	shrink_program_ = link(SHRINK_SHADER);
	light_program_ = link(LIGHT_SHADER);
	if(images_.empty() || !shrink_program_ || !light_program_)
	{
		Destroy();
		return false;
	}
	shrink_transform_ = glGetUniformLocation(shrink_program_, "uTransform");
	shrink_keep_ = glGetUniformLocation(shrink_program_, "uKeep");
	shrink_hdr_ = glGetUniformLocation(shrink_program_, "uHdr");
	glUseProgram(shrink_program_);
	glUniform1i(glGetUniformLocation(shrink_program_, "uVideo"), 0);
	glUniform1i(glGetUniformLocation(shrink_program_, "uBefore"), 1);
	glUniform2f(glGetUniformLocation(shrink_program_, "uPatch"), 1.0f / SMALL_WIDTH, 1.0f / SMALL_HEIGHT);
	light_margin_ = glGetUniformLocation(light_program_, "uMargin");
	light_tall_ = glGetUniformLocation(light_program_, "uTall");
	light_linearise_ = glGetUniformLocation(light_program_, "uLinearise");
	light_room_ = glGetUniformLocation(light_program_, "uRoom");
	glUseProgram(light_program_);
	glUniform1i(glGetUniformLocation(light_program_, "uSmall"), 0);
	glUseProgram(0);

	glGenTextures(2, small_);
	for(GLuint texture : small_)
	{
		glBindTexture(GL_TEXTURE_2D, texture);
		glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, SMALL_WIDTH, SMALL_HEIGHT);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
		glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
	}
	glBindTexture(GL_TEXTURE_2D, 0);
	glGenFramebuffers(1, &framebuffer_);
	glGenVertexArrays(1, &vertex_array_);

	// A layer may only show a swapchain that has had a picture released into it: start with nothing.
	uint32_t index = 0;
	if(XR_SUCCEEDED(xrAcquireSwapchainImage(swapchain_, nullptr, &index)))
	{
		XrSwapchainImageWaitInfo wait = {XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO};
		wait.timeout = XR_INFINITE_DURATION;
		if(XR_SUCCEEDED(xrWaitSwapchainImage(swapchain_, &wait)) && index < images_.size())
		{
			glBindFramebuffer(GL_FRAMEBUFFER, framebuffer_);
			glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, images_[index], 0);
			glViewport(0, 0, width_, height_);
			glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
			glClear(GL_COLOR_BUFFER_BIT);
			glBindFramebuffer(GL_FRAMEBUFFER, 0);
		}
		xrReleaseSwapchainImage(swapchain_, nullptr);
	}
	LOGI("Ambient light ready: %dx%d, format 0x%x", width_, height_, format_);
	return true;
}

void AmbientLight::Destroy()
{
	if(shrink_program_)
		glDeleteProgram(shrink_program_);
	if(light_program_)
		glDeleteProgram(light_program_);
	if(small_[0])
		glDeleteTextures(2, small_);
	if(framebuffer_)
		glDeleteFramebuffers(1, &framebuffer_);
	if(vertex_array_)
		glDeleteVertexArrays(1, &vertex_array_);
	if(swapchain_ != XR_NULL_HANDLE)
		xrDestroySwapchain(swapchain_);
	shrink_program_ = light_program_ = 0;
	small_[0] = small_[1] = 0;
	framebuffer_ = vertex_array_ = 0;
	swapchain_ = XR_NULL_HANDLE;
	images_.clear();
	small_filled_ = false;
}

void AmbientLight::Render(GLuint video, const float *transform, bool hdr, bool room)
{
	if(swapchain_ == XR_NULL_HANDLE || !video)
		return;
	uint32_t index = 0;
	if(XR_FAILED(xrAcquireSwapchainImage(swapchain_, nullptr, &index)))
		return;
	XrSwapchainImageWaitInfo wait = {XR_TYPE_SWAPCHAIN_IMAGE_WAIT_INFO};
	wait.timeout = XR_INFINITE_DURATION;
	if(XR_FAILED(xrWaitSwapchainImage(swapchain_, &wait)) || index >= images_.size())
	{
		xrReleaseSwapchainImage(swapchain_, nullptr);
		return;
	}

	glDisable(GL_BLEND);
	glDisable(GL_DEPTH_TEST);
	glDisable(GL_SCISSOR_TEST);
	glBindVertexArray(vertex_array_);
	glBindFramebuffer(GL_FRAMEBUFFER, framebuffer_);
	const GLenum one[1] = {GL_COLOR_ATTACHMENT0};

	// The picture, shrunk and mixed with the last one.
	int next = small_newest_ == 0 ? 1 : 0;
	glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, small_[next], 0);
	glDrawBuffers(1, one);
	glViewport(0, 0, SMALL_WIDTH, SMALL_HEIGHT);
	glUseProgram(shrink_program_);
	glUniformMatrix4fv(shrink_transform_, 1, GL_FALSE, transform);
	glUniform1f(shrink_keep_, small_filled_ ? 0.86f : 0.0f);
	glUniform1f(shrink_hdr_, hdr ? 1.0f : 0.0f);
	glActiveTexture(GL_TEXTURE1);
	glBindTexture(GL_TEXTURE_2D, small_[small_newest_]);
	glActiveTexture(GL_TEXTURE0);
	glBindTexture(GL_TEXTURE_EXTERNAL_OES, video);
	glDrawArrays(GL_TRIANGLES, 0, 3);
	small_newest_ = next;
	small_filled_ = true;

	// The frame and the light, from it.
	glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, images_[index], 0);
	glViewport(0, 0, width_, height_);
	glUseProgram(light_program_);
	glUniform1f(light_margin_, MARGIN);
	glUniform1f(light_tall_, 1.0f / aspect_);
	glUniform1f(light_linearise_, format_ == GL_SRGB8_ALPHA8 ? 1.0f : 0.0f);
	glUniform1f(light_room_, room ? 1.0f : 0.0f);
	glBindTexture(GL_TEXTURE_2D, small_[small_newest_]);
	glDrawArrays(GL_TRIANGLES, 0, 3);

	glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
	glBindFramebuffer(GL_FRAMEBUFFER, 0);
	glBindTexture(GL_TEXTURE_2D, 0);
	glBindTexture(GL_TEXTURE_EXTERNAL_OES, 0);
	glActiveTexture(GL_TEXTURE1);
	glBindTexture(GL_TEXTURE_2D, 0);
	glActiveTexture(GL_TEXTURE0);
	glBindVertexArray(0);
	glUseProgram(0);
	xrReleaseSwapchainImage(swapchain_, nullptr);
}
