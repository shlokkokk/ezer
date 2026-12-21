package com.shlok.ezer.cap.phone.shell

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.FileDescriptor
import java.lang.reflect.InvocationTargetException
import kotlin.math.abs

/** System APIs as declared by AOSP; unlike ordinary voice playback these tag the PSTN path. */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "MissingPermission")
internal class CallAudioRedirectApi {
    private val integer = Int::class.javaPrimitiveType!!
    private val pstn = AudioManager::class.java.getField("CALL_REDIRECT_PSTN").getInt(null)
    private val usage = AudioAttributes::class.java.getField("USAGE_CALL_ASSISTANT").getInt(null)
    private val systemUsage = AudioAttributes.Builder::class.java.getMethod("setSystemUsage", integer)
    private val capturePreset = AudioAttributes.Builder::class.java.getMethod("setInternalCapturePreset", integer)
    private val recordAttributes = AudioRecord.Builder::class.java.getMethod("setAudioAttributes", AudioAttributes::class.java)
    private val recordMode = AudioRecord.Builder::class.java.getMethod("setCallRedirectionMode", integer)
    private val trackMode = AudioTrack.Builder::class.java.getMethod("setCallRedirectionMode", integer)

    fun record(builder: AudioRecord.Builder): AudioRecord {
        val attr = AudioAttributes.Builder()
        capturePreset.invoke(attr, MediaRecorder.AudioSource.VOICE_DOWNLINK)
        recordAttributes.invoke(builder, attr.build())
        recordMode.invoke(builder, pstn)
        return builder.build()
    }

    fun track(builder: (AudioAttributes) -> AudioTrack.Builder): AudioTrack {
        val attr = AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        systemUsage.invoke(attr, usage)
        val playback = builder(attr.build())
        trackMode.invoke(playback, pstn)
        return playback.build()
    }
}

internal object ShellCallAudioUtil {
    fun format(rate: Int, mask: Int) = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(mask).build()

    fun nonBlocking(fd: FileDescriptor) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) error("Non-blocking pipes need Android 11+.")
        val flags = Os.fcntlInt(fd, OsConstants.F_GETFL, 0)
        Os.fcntlInt(fd, OsConstants.F_SETFL, flags or OsConstants.O_NONBLOCK)
    }

    inline fun noWouldBlock(block: () -> Int): Int = try {
        block()
    } catch (e: ErrnoException) {
        if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) 0 else throw e
    }

    fun pcmPeak(bytes: ByteArray, length: Int): Int {
        var max = 0
        for (i in 0 until length - 1 step 2) {
            val sample = (bytes[i].toInt() and 255) or (bytes[i + 1].toInt() shl 8)
            max = maxOf(max, abs(sample))
        }
        return max
    }

    fun routeDevice(type: Int?, name: CharSequence?, rates: IntArray?): String {
        if (type == null) return "none"
        val label = name?.toString()?.trim()?.take(32)?.takeIf { it.isNotEmpty() }?.let { " '$it'" }.orEmpty()
        val supported = rates?.takeIf { it.isNotEmpty() }?.joinToString("/")?.let { " ${it}Hz" } ?: " any rate"
        return "type $type$label$supported"
    }

    fun failure(reason: String) = Bundle().apply {
        putBoolean("ready", false)
        putBoolean("verified", false)
        putBoolean("active", false)
        putString("reason", reason)
    }

    fun describe(error: Throwable): String {
        val cause = (error as? InvocationTargetException)?.targetException ?: error
        return cause.message ?: cause.javaClass.simpleName
    }

    fun requireTelephonyRoutes(rxDevice: Int, txDevice: Int) {
        check(rxDevice < 0 || rxDevice == AudioDeviceInfo.TYPE_TELEPHONY) {
            "Downlink unexpectedly routed to device type $rxDevice."
        }
        check(txDevice < 0 || txDevice == AudioDeviceInfo.TYPE_TELEPHONY) {
            "Uplink unexpectedly routed to device type $txDevice."
        }
    }
}
