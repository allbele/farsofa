// SPDX-License-Identifier: AGPL-3.0-only

package app.farsofa.vr.stream

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import app.farsofa.vr.core.Diagnostics
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Cuts a stream of mono samples into the blocks the console's voice codec takes: exactly [FRAME_SAMPLES]
 * samples per channel, interleaved when there are two channels. What is left over waits for the next
 * read. Kept free of Android so that it can be tested on its own.
 */
class MicFramer(private val channels: Int) {
    private val pending = ShortArray(FRAME_SAMPLES)
    private var pendingCount = 0
    private val block = ShortArray(FRAME_SAMPLES * channels)

    /**
     * Feeds [count] mono samples from [mono]; [emit] gets one full block per [FRAME_SAMPLES] samples
     * completed. The array handed to [emit] is reused, so it must be copied before [emit] returns.
     */
    fun push(mono: ShortArray, count: Int, emit: (ShortArray) -> Unit) {
        var from = 0
        while (from < count) {
            val take = minOf(FRAME_SAMPLES - pendingCount, count - from)
            System.arraycopy(mono, from, pending, pendingCount, take)
            pendingCount += take
            from += take
            if (pendingCount == FRAME_SAMPLES) {
                for (i in 0 until FRAME_SAMPLES) for (c in 0 until channels) block[i * channels + c] = pending[i]
                pendingCount = 0
                emit(block)
            }
        }
    }

    companion object {
        /** 10 ms at 48 kHz, the frame the console's codec works in. */
        const val FRAME_SAMPLES = 480
    }
}

/**
 * The player's voice from the headset's microphone, handed on in 10 ms blocks. There is a recorder
 * only between [start] and [stop]: muting releases the microphone altogether instead of merely
 * ignoring what it hears. 48 kHz is what the console's codec was set up for; a device that refuses
 * it is not resampled, the microphone just stays closed.
 */
class MicCapture(private val onBlock: (ByteBuffer) -> Unit, private val onFailed: () -> Unit = {}) {
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    private var effects = emptyList<android.media.audiofx.AudioEffect>()
    @Volatile private var running = false

    val isOpen: Boolean get() = record != null

    /** Opens the microphone. Returns null when it is open, or why it could not be (never any audio). */
    @SuppressLint("MissingPermission") // asked before the preference could be turned on; checked again by the caller
    fun start(channels: Int): String? {
        if (record != null) return null
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) return "48 kHz mono not supported ($minimum)"
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, MicFramer.FRAME_SAMPLES * 2 * 8),
            )
        } catch (e: Exception) {
            return "recorder ${e.javaClass.simpleName}"
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED || recorder.sampleRate != RATE) {
            recorder.release()
            return "recorder not initialized at 48 kHz"
        }
        // Echo, noise and level control are the system's; each is used only where the device has it.
        val active = mutableListOf<android.media.audiofx.AudioEffect>()
        val names = mutableListOf<String>()
        fun <T : android.media.audiofx.AudioEffect> add(name: String, available: Boolean, create: () -> T?) {
            if (!available) return
            try {
                create()?.let { it.enabled = true; active += it; names += name }
            } catch (e: Exception) {
                Diagnostics.event("mic effect $name failed: ${e.javaClass.simpleName}")
            }
        }
        val session = recorder.audioSessionId
        add("echo-canceler", AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler.create(session) }
        add("noise-suppressor", NoiseSuppressor.isAvailable()) { NoiseSuppressor.create(session) }
        add("auto-gain", AutomaticGainControl.isAvailable()) { AutomaticGainControl.create(session) }
        Diagnostics.event("mic effects active: ${if (names.isEmpty()) "none" else names.joinToString()}")
        effects = active
        try {
            recorder.startRecording()
        } catch (e: Exception) {
            release(recorder)
            return "start ${e.javaClass.simpleName}"
        }
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            release(recorder)
            return "microphone busy"
        }
        record = recorder
        running = true
        val framer = MicFramer(channels)
        // Allocated once: the native side reads straight from this memory.
        val out = ByteBuffer.allocateDirect(MicFramer.FRAME_SAMPLES * channels * 2).order(ByteOrder.nativeOrder())
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val mono = ShortArray(MicFramer.FRAME_SAMPLES)
            while (running) {
                val read = recorder.read(mono, 0, mono.size)
                if (read <= 0) {
                    if (read < 0 && running) {
                        // Tell the owner, or the button would go on showing an open microphone that sends nothing.
                        Diagnostics.event("mic failed: read error $read")
                        onFailed()
                        break
                    }
                    continue
                }
                framer.push(mono, read) { samples ->
                    out.clear()
                    out.asShortBuffer().put(samples)
                    out.limit(out.capacity())
                    if (running) onBlock(out)
                }
            }
        }, "farsofa-mic").also { it.start() }
        return null
    }

    /** Stops listening and gives the microphone back. Nothing is delivered after this returns. */
    fun stop() {
        running = false
        val reading = thread
        thread = null
        // The read ends within a block's time once the recorder stops.
        record?.let { try { it.stop() } catch (_: Exception) {} }
        reading?.let { if (it !== Thread.currentThread()) it.join(1000) }
        record?.let { release(it) }
        record = null
    }

    private fun release(recorder: AudioRecord) {
        effects.forEach { try { it.release() } catch (_: Exception) {} }
        effects = emptyList()
        recorder.release()
    }

    companion object {
        const val RATE = 48000
    }
}
