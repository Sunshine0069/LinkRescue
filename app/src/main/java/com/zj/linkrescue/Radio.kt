package com.zj.linkrescue

import android.Manifest.permission.RECORD_AUDIO
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.ByteString
import okio.ByteString.Companion.toByteString

private const val RATE = 8000
private const val PACKET = 640 // 40 ms, mono PCM16

data class RadioState(
    val members: Int = 0,
    val speaker: String = "",
    val played: Int = 0,
    val requesting: Boolean = false,
    val talking: Boolean = false,
    val remaining: Int = 0,
    val message: String = ""
)

class Radio(
    private val context: Context,
    private val scope: CoroutineScope,
    private val control: (String) -> String?,
    private val send: (ByteString) -> Boolean
) {
    private val state = MutableStateFlow(RadioState())
    val ui = state.asStateFlow()
    private var joined = false
    private var request: String? = null
    private var timeout: Job? = null
    private var recording: Job? = null
    private var playback: Job? = null
    private var incoming: Channel<ByteString>? = null

    fun join() {
        joined = true
        control("PTT_JOIN")
    }

    fun registered() {
        if (joined) join()
    }

    fun leave() {
        if (joined) control("PTT_LEAVE")
        joined = false
        disconnected()
    }

    fun disconnected() {
        resetMic()
        stopListening()
        state.value = RadioState()
    }

    fun press() {
        val current = state.value
        if (!joined || current.members == 0 || current.speaker.isNotEmpty() || request != null) return
        stopListening()
        request = control("PTT_REQUEST") ?: return
        state.value = current.copy(requesting = true, message = "")
        timeout = scope.launch {
            delay(3000)
            release("话权申请超时，请重试")
        }
    }

    fun release(message: String = "") {
        if (request == null) return
        resetMic()
        control("PTT_RELEASE")
        state.value = state.value.copy(requesting = false, talking = false, remaining = 0, message = message)
    }

    private fun resetMic() {
        request = null
        timeout?.cancel()
        recording?.cancel()
        recording = null
    }

    fun update(speaker: String, members: Int, grant: String, self: String) {
        if (!joined) return
        val old = state.value
        if (old.speaker != speaker) {
            if (speaker.isEmpty()) {
                // Let the final queued syllable finish before releasing the output.
                incoming?.close()
                incoming = null
            } else stopListening()
        }
        state.value = old.copy(speaker = speaker, members = members,
            played = if (speaker.isNotEmpty() && speaker != old.speaker) 0 else old.played)
        if (speaker == self) {
            if (request == grant && !old.talking) startMic(grant)
        } else if (old.talking || (old.requesting && speaker.isNotEmpty())) {
            resetMic()
            state.value = RadioState(members, speaker, message = if (old.talking) "话权已释放" else "频道忙，请松开后重试")
        }
    }

    private fun startMic(token: String) {
        timeout?.cancel()
        state.value = state.value.copy(requesting = false, talking = true, remaining = 30)
        timeout = scope.launch {
            val until = SystemClock.elapsedRealtime() + 30000
            while (true) {
                delay(1000)
                val left = until - SystemClock.elapsedRealtime()
                if (left <= 0) break
                state.value = state.value.copy(remaining = ((left + 999) / 1000).toInt())
            }
            release("已达 30 秒，请松开后重试")
        }
        recording = scope.launch(Dispatchers.IO) {
            try {
                if (context.checkSelfPermission(RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                    throw SecurityException()
                val input = AudioFormat.CHANNEL_IN_MONO
                val pcm = AudioFormat.ENCODING_PCM_16BIT
                val size = maxOf(PACKET * 4, AudioRecord.getMinBufferSize(RATE, input, pcm))
                val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, input, pcm, size)
                try {
                    ensureActive()
                    mic.startRecording()
                    check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                    val buffer = ByteArray(PACKET)
                    while (isActive) {
                        val count = mic.read(buffer, 0, PACKET)
                        check(count > 0)
                        if (count == PACKET) withContext(Dispatchers.Main.immediate) {
                            if (request == token && !send(buffer.toByteString())) release("网络拥塞，已停止发言")
                        }
                    }
                } finally {
                    runCatching { mic.stop() }
                    mic.release()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main.immediate) {
                    if (request == token) release("录音失败，请检查麦克风权限和占用")
                }
            }
        }
    }

    private fun stopListening() {
        playback?.cancel()
        incoming?.cancel()
        incoming = null
        playback = null
    }

    fun receive(packet: ByteString) {
        val current = state.value
        if (!joined || current.talking || current.speaker.isEmpty() || packet.size != PACKET) return
        if (incoming == null) {
            val frames = Channel<ByteString>(6, BufferOverflow.DROP_OLDEST)
            incoming = frames
            playback = scope.launch(Dispatchers.IO) {
                try {
                    val output = AudioFormat.CHANNEL_OUT_MONO
                    val pcm = AudioFormat.ENCODING_PCM_16BIT
                    val track = AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(AudioFormat.Builder().setChannelMask(output)
                            .setEncoding(pcm).setSampleRate(RATE).build())
                        .setBufferSizeInBytes(maxOf(PACKET * 3, AudioTrack.getMinBufferSize(RATE, output, pcm)))
                        .build()
                    try {
                        track.play()
                        for (frame in frames) {
                            ensureActive()
                            check(track.write(frame.toByteArray(), 0, PACKET) == PACKET)
                            withContext(Dispatchers.Main.immediate) {
                                if (incoming === frames) state.value = state.value.copy(played = state.value.played + 1)
                            }
                        }
                        track.stop()
                    } finally {
                        track.release()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main.immediate) {
                        if (incoming === frames) state.value = state.value.copy(message = "播放失败，请检查音频输出")
                    }
                }
            }
        }
        incoming?.trySend(packet)
    }
}
