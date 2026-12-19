package com.example.lanwalkie

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 纯 TCP 长连接半双工对讲引擎。
 * 采样率 16000Hz / 单声道 / PCM 16bit
 * 帧格式：4 字节长度头 + PCM 数据
 */
class AudioEngine {

    companion object {
        private const val TAG = "AudioEngine"
        private const val SAMPLE_RATE = 16000
        private const val CHANNEL_CONFIG_IN = AudioFormat.CHANNEL_IN_MONO
        private const val CHANNEL_CONFIG_OUT = AudioFormat.CHANNEL_OUT_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        private const val BUFFER_SIZE_FACTOR = 2
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var serverSocket: ServerSocket? = null
    private var clientSocket: Socket? = null
    private var dataOutputStream: DataOutputStream? = null
    private var dataInputStream: DataInputStream? = null

    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null

    private var receiveJob: Job? = null
    private var sendJob: Job? = null

    private val isSpeaking = AtomicBoolean(false)
    private val isConnected = AtomicBoolean(false)
    private val isListening = AtomicBoolean(false)

    var onStatusChanged: ((String) -> Unit)? = null
    var onLocalIpReady: ((String) -> Unit)? = null

    private val minBufferSize = AudioRecord.getMinBufferSize(
        SAMPLE_RATE, CHANNEL_CONFIG_IN, AUDIO_FORMAT
    ).coerceAtLeast(1024)

    private val bufferSize = minBufferSize * BUFFER_SIZE_FACTOR

    // ==================== 网络部分 ====================

    fun startServer(port: Int) {
        if (isListening.get() || isConnected.get()) {
            onStatusChanged?.invoke("已在运行中")
            return
        }
        scope.launch {
            try {
                serverSocket = ServerSocket(port).apply {
                    reuseAddress = true
                }
                isListening.set(true)
                onStatusChanged?.invoke("等待连接 (端口 $port)")
                Log.d(TAG, "Server listening on port $port")

                val socket = serverSocket!!.accept()
                setupSocket(socket)
            } catch (e: Exception) {
                if (e is SocketException && e.message?.contains("Socket closed") == true) {
                    onStatusChanged?.invoke("监听已停止")
                } else {
                    Log.e(TAG, "Server error", e)
                    onStatusChanged?.invoke("监听失败: ${e.message}")
                }
                cleanup()
            }
        }
    }

    fun connectTo(ip: String, port: Int) {
        if (isListening.get() || isConnected.get()) {
            onStatusChanged?.invoke("已在运行中")
            return
        }
        scope.launch {
            try {
                onStatusChanged?.invoke("正在连接...")
                val socket = Socket(ip, port)
                setupSocket(socket)
            } catch (e: Exception) {
                Log.e(TAG, "Connect error", e)
                onStatusChanged?.invoke("连接失败: ${e.message}")
                cleanup()
            }
        }
    }

    private fun setupSocket(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            clientSocket = socket
            dataOutputStream = DataOutputStream(socket.getOutputStream())
            dataInputStream = DataInputStream(socket.getInputStream())
            isConnected.set(true)
            isListening.set(false)
            onStatusChanged?.invoke("已连接")
            Log.d(TAG, "Socket connected, tcpNoDelay=${socket.tcpNoDelay}")

            initAudioTrack()
            startReceiving()
        } catch (e: Exception) {
            Log.e(TAG, "Setup socket failed", e)
            onStatusChanged?.invoke("连接建立失败: ${e.message}")
            cleanup()
        }
    }

    // ==================== 音频接收 ====================

    private fun initAudioTrack() {
        try {
            audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AUDIO_FORMAT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(CHANNEL_CONFIG_OUT)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            audioTrack?.play()
            Log.d(TAG, "AudioTrack started")
        } catch (e: Exception) {
            Log.e(TAG, "AudioTrack init failed", e)
        }
    }

    private fun startReceiving() {
        receiveJob?.cancel()
        receiveJob = scope.launch {
            val dis = dataInputStream ?: return@launch
            val track = audioTrack
            try {
                while (isActive && isConnected.get()) {
                    // 读取 4 字节大端长度头（与 DataOutputStream.writeInt 对应）
                    val length = dis.readInt()

                    if (length <= 0 || length > bufferSize * 4) {
                        Log.w(TAG, "Invalid frame length: $length")
                        continue
                    }

                    val data = ByteArray(length)
                    dis.readFully(data)

                    // 只有在自己没在说话时才播放，避免回声（半双工）
                    if (!isSpeaking.get() && track != null) {
                        track.write(data, 0, length)
                    }
                }
            } catch (e: Exception) {
                if (isConnected.get()) {
                    Log.e(TAG, "Receive error", e)
                    onStatusChanged?.invoke("连接已断开")
                }
                cleanup()
            }
        }
    }

    // ==================== 音频发送（按住说话） ====================

    fun startSpeaking() {
        if (!isConnected.get() || isSpeaking.get()) return
        isSpeaking.set(true)

        sendJob?.cancel()
        sendJob = scope.launch {
            try {
                val record = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE,
                    CHANNEL_CONFIG_IN,
                    AUDIO_FORMAT,
                    bufferSize
                )
                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    Log.e(TAG, "AudioRecord init failed")
                    isSpeaking.set(false)
                    return@launch
                }
                audioRecord = record
                record.startRecording()
                Log.d(TAG, "Recording started")

                val buffer = ByteArray(bufferSize)
                val dos = dataOutputStream

                while (isActive && isSpeaking.get() && isConnected.get()) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read > 0 && dos != null) {
                        // 写入 4 字节大端长度头
                        dos.writeInt(read)
                        dos.write(buffer, 0, read)
                        dos.flush()
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Send error", e)
                if (isConnected.get()) {
                    onStatusChanged?.invoke("发送异常: ${e.message}")
                }
            } finally {
                stopRecordingInternal()
            }
        }
    }

    fun stopSpeaking() {
        isSpeaking.set(false)
        // sendJob 会在循环中自然退出并清理
    }

    private fun stopRecordingInternal() {
        try {
            audioRecord?.apply {
                if (state == AudioRecord.STATE_INITIALIZED) {
                    stop()
                }
                release()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Stop record error", e)
        }
        audioRecord = null
    }

    // ==================== 断开与清理 ====================

    fun disconnect() {
        onStatusChanged?.invoke("正在断开...")
        cleanup()
        onStatusChanged?.invoke("已断开")
    }

    private fun cleanup() {
        isSpeaking.set(false)
        isConnected.set(false)
        isListening.set(false)

        receiveJob?.cancel()
        receiveJob = null
        sendJob?.cancel()
        sendJob = null

        try {
            dataOutputStream?.close()
        } catch (_: Exception) {}
        dataOutputStream = null

        try {
            dataInputStream?.close()
        } catch (_: Exception) {}
        dataInputStream = null

        try {
            clientSocket?.close()
        } catch (_: Exception) {}
        clientSocket = null

        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        serverSocket = null

        stopRecordingInternal()

        try {
            audioTrack?.apply {
                stop()
                release()
            }
        } catch (_: Exception) {}
        audioTrack = null
    }

    fun release() {
        cleanup()
        scope.cancel()
    }

    fun isCurrentlyConnected(): Boolean = isConnected.get()
    fun isCurrentlyListening(): Boolean = isListening.get()
}
