package com.shlok.ezer.cap.phone.shell

import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.core.engine.model.Pcm16
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import java.io.DataOutputStream
import kotlin.concurrent.thread

@SuppressLint("PrivateApi", "MissingPermission")
internal class ShellSystemAudio(private val context: Context) {
    /** Null when it did not work. [info] then says why. */
    fun record(seconds: Int, info: Bundle): ParcelFileDescriptor? = try {
        val (fd, meta) = open(seconds)
        info.putAll(meta)
        fd
    } catch (t: Throwable) {
        EzerLog.w(TAG, "recordSystemAudio failed", t)
        info.putString("error", t.message ?: t.javaClass.simpleName)
        null
    }

    fun open(seconds: Int): Pair<ParcelFileDescriptor, Bundle> {
        val secs = seconds.coerceIn(1, MAX_SECONDS)
        var source = "playback_capture"
        var projection: MediaProjection? = null  // one per recording: two tasks can record at the same time
        val record = runCatching { playbackCapture { projection = it } }.getOrElse { e ->
            EzerLog.w(TAG, "playback capture unavailable, trying submix", e)
            source = "submix"
            submix()
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            projection?.let { p -> runCatching { p.stop() } }
            error("AudioRecord did not initialize.")
        }
        val pipe = ParcelFileDescriptor.createPipe()
        thread(name = "ezer-system-audio", isDaemon = true) {
            val total = secs * RATE * FRAME
            try {
                DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).buffered()).use { out ->
                    out.write(header(total))
                    record.startRecording()
                    val buf = ByteArray(RATE / 10 * FRAME)
                    var left = total
                    while (left > 0) {
                        val n = record.read(buf, 0, minOf(buf.size, left))
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        left -= n
                    }
                    while (left > 0) { val n = minOf(buf.size, left); buf.fill(0, 0, n); out.write(buf, 0, n); left -= n }
                }
            } catch (t: Throwable) {
                EzerLog.w(TAG, "system audio capture stopped", t)
            } finally {
                runCatching { record.stop() }
                record.release()
                projection?.let { p -> runCatching { p.stop() } }
            }
        }
        return pipe[0] to Bundle().apply { putString("source", source); putInt("seconds", secs) }
    }


    private fun format() = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()

    private fun bufferSize() = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT), RATE / 5 * FRAME)

    private fun playbackCapture(opened: (MediaProjection) -> Unit): AudioRecord {
        val sm = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "media_projection") as IBinder
        val mgr = Class.forName("android.media.projection.IMediaProjectionManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, sm)
        val create = mgr.javaClass.methods.first { it.name == "createProjection" }
        val args: Array<Any?> = when (create.parameterTypes.size) {
            4 -> arrayOf(android.os.Process.myUid(), ShellContext.SHELL_PACKAGE, 0, false)
            5 -> arrayOf(android.os.Process.myUid(), ShellContext.SHELL_PACKAGE, 0, false, 0)
            else -> error("Unknown createProjection signature")
        }
        val impl = create.invoke(mgr, *args)
        val implClass = Class.forName("android.media.projection.IMediaProjection")
        val ctor = MediaProjection::class.java.declaredConstructors.first { c ->
            c.parameterTypes.size >= 2 && c.parameterTypes[0] == Context::class.java && c.parameterTypes[1] == implClass
        }.apply { isAccessible = true }
        val p = (if (ctor.parameterTypes.size == 2) ctor.newInstance(context, impl) else ctor.newInstance(context, impl, null)) as MediaProjection
        opened(p)
        val config = AudioPlaybackCaptureConfiguration.Builder(p)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        return AudioRecord.Builder().apply {
            if (Build.VERSION.SDK_INT >= 31) setContext(context)
            setAudioFormat(format()); setBufferSizeInBytes(bufferSize()); setAudioPlaybackCaptureConfig(config)
        }.build()
    }

    private fun submix(): AudioRecord = AudioRecord.Builder().apply {
        if (Build.VERSION.SDK_INT >= 31) setContext(context)
        setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX); setAudioFormat(format()); setBufferSizeInBytes(bufferSize())
    }.build()

    private fun header(dataBytes: Int): ByteArray = Pcm16.wavHeader(dataBytes, RATE, FRAME / 2)

    companion object {
        private const val TAG = "EzerSystemAudio"
        const val RATE = 44_100
        const val FRAME = 4
        const val MAX_SECONDS = 600
    }
}
