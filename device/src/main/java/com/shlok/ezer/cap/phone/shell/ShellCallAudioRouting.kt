package com.shlok.ezer.cap.phone.shell

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.os.Build

internal object ShellCallAudioRouting {
    internal const val ROUTE_TIMEOUT_MS = 700L
    private const val CAPTURE_RATE = 16000
    private const val PLAY_RATE = 24000

    internal fun routeSummary(
        record: AudioRecord?,
        track: AudioTrack?,
        telephonyOutput: () -> AudioDeviceInfo?,
    ): String = runCatching {
        val rx = record?.routedDevice
        val tx = track?.routedDevice
        val pstnTx = if (tx?.type == AudioDeviceInfo.TYPE_TELEPHONY) "" else
            telephonyOutput().let { ", telephony tx " + ShellCallAudioUtil.routeDevice(it?.type, it?.productName, it?.sampleRates) }
        "rx " + ShellCallAudioUtil.routeDevice(rx?.type, rx?.productName, rx?.sampleRates) + " stream ${record?.sampleRate ?: -1}Hz, " +
            "tx " + ShellCallAudioUtil.routeDevice(tx?.type, tx?.productName, tx?.sampleRates) + " stream ${track?.sampleRate ?: -1}Hz" + pstnTx
    }.getOrElse { "route unreadable (${it.javaClass.simpleName})" }

    internal fun recordBuilder(context: Context) = AudioRecord.Builder().apply {
        if (Build.VERSION.SDK_INT >= 31) setContext(context)
        setAudioFormat(ShellCallAudioUtil.format(CAPTURE_RATE, AudioFormat.CHANNEL_IN_MONO))
        val minimum = AudioRecord.getMinBufferSize(CAPTURE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "16 kHz downlink PCM format is unavailable." }
        setBufferSizeInBytes(maxOf(minimum, CAPTURE_RATE / 10 * 2))
    }

    internal fun trackBuilder(context: Context, attributes: AudioAttributes) = AudioTrack.Builder().apply {
        if (Build.VERSION.SDK_INT >= 34) setContext(context)
        setAudioAttributes(attributes)
        setAudioFormat(ShellCallAudioUtil.format(PLAY_RATE, AudioFormat.CHANNEL_OUT_MONO))
        setTransferMode(AudioTrack.MODE_STREAM)
        val minimum = AudioTrack.getMinBufferSize(PLAY_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "24 kHz uplink PCM format is unavailable." }
        setBufferSizeInBytes(maxOf(minimum, PLAY_RATE / 20 * 2))
    }

    internal fun writePlaybackPrime(
        bytes: Int,
        nowMs: () -> Long,
        awaitRetry: (Long) -> Unit,
        ensureActive: () -> Unit,
        write: (Int, Int) -> Int,
    ): Int {
        require(bytes > 0 && bytes % 2 == 0)
        val deadline = nowMs() + 100L
        var accepted = 0
        while (accepted < bytes) {
            ensureActive()
            val count = write(accepted, bytes - accepted)
            check(count >= 0) { "Uplink prime write failed ($count)." }
            check(count <= bytes - accepted && count % 2 == 0) { "Uplink prime returned an invalid byte count ($count)." }
            accepted += count
            if (accepted == bytes) return accepted
            // Zero and short transfers are valid for WRITE_NON_BLOCKING. Queue the full
            // silence threshold before waiting for the telephony route, without turning
            // a single temporary zero into a failed interruption or waiting indefinitely.
            val remaining = deadline - nowMs()
            check(remaining > 0L) { "Uplink track did not accept its initial silence within 100 ms." }
            if (count == 0) awaitRetry(minOf(5L, remaining))
        }
        return accepted
    }

    /** Startup only: private pipes and silence priming permit a bounded TX migration. */
    internal fun awaitStartupRoute(
        backend: Int,
        nowMs: () -> Long,
        awaitRetry: (Long) -> Unit,
        ensureActive: () -> Unit,
        sampleRoutes: () -> Pair<Int, Int>,
        primeSilence: (() -> Unit) -> Unit,
    ) {
        fun guardedSample(): Pair<Int, Int> {
            ensureActive()
            return sampleRoutes().also { (rx, _) ->
                // Capture already runs and can buffer frames before the pipes are exposed.
                // Never tolerate a known wrong RX; those frames could otherwise leak later.
                ShellCallAudioUtil.requireTelephonyRoutes(rx, -1)
            }
        }
        primeSilence { guardedSample() }
        val deadline = nowMs() + ROUTE_TIMEOUT_MS
        do {
            val (_, tx) = guardedSample()
            // A redirection track may hide its physical sink; a known speaker is never ready.
            if (tx == AudioDeviceInfo.TYPE_TELEPHONY || backend == ShellCallAudio.REDIRECT && tx < 0) return
            val remaining = deadline - nowMs()
            check(remaining > 0L) { "Uplink telephony route was not confirmed." }
            awaitRetry(minOf(20L, remaining))
        } while (true)
    }

    internal fun candidates(mode: Int, direct: Boolean, redirect: Boolean): List<Int> {
        val order = when (mode) {
            ShellCallAudio.AUTO, ShellCallAudio.DIRECT -> listOf(ShellCallAudio.DIRECT, ShellCallAudio.REDIRECT)
            ShellCallAudio.REDIRECT -> listOf(ShellCallAudio.REDIRECT, ShellCallAudio.DIRECT)
            else -> return emptyList()
        }
        return order.filter { if (it == ShellCallAudio.DIRECT) direct else redirect }
    }
}
