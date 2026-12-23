package com.shlok.ezer.cap.phone.shell

/** Retain only scalar observations; the recording configuration may disappear after stop. */
internal data class RecordingDiagnostics(
    val silenced: Boolean,
    val source: Int,
    val clientRate: Int,
    val clientChannels: Int,
    val clientEncoding: Int,
    val deviceRate: Int,
    val deviceChannels: Int,
    val deviceEncoding: Int,
)

internal enum class UplinkFlushStage { NONE, DRAIN, PAUSE, FLUSH, PLAY, PRIME, DONE }

/** Counts only intervals corroborated by fresh, consecutive framework observations. */
internal class CaptureSilenceDiagnostics {
    var maxMs = 0L
        private set
    private var firstSilencedAtMs = -1L
    private var lastSilencedAtMs = -1L

    fun observe(silenced: Boolean?, atMs: Long): Boolean {
        if (silenced != true) {
            firstSilencedAtMs = -1L
            lastSilencedAtMs = -1L
            return false
        }
        if (lastSilencedAtMs < 0L || atMs - lastSilencedAtMs !in 0L..ShellCallAudio.MAX_CAPTURE_SILENCE_POLL_GAP_MS) {
            firstSilencedAtMs = atMs
        }
        lastSilencedAtMs = atMs
        val spanMs = atMs - firstSilencedAtMs
        maxMs = maxOf(maxMs, spanMs)
        return spanMs >= ShellCallAudio.MAX_CAPTURE_SILENCED_MS
    }
}

/** Scalar uplink observations only. Session serializes access under its I/O lock. */
internal class PlaybackDiagnostics {
    var writeZeroCount = 0L
        private set
    var playbackHeadFrames = -1L
        private set
    var playbackEpoch = 0L
        private set
    var playbackEpochDataBytes = 0L
        private set
    var playbackPrimeFrames = 0L
        private set
    var flushMaxMs = 0L
        private set
    var rebuildCount = 0L
        private set
    var rebuildDroppedBytes = 0L
        private set
    private var zeroSinceMs = -1L
    private var completedZeroMaxMs = 0L
    private var lastWriteMs = -1L
    private var stoppedAtMs = -1L
    private var lastHeadFrames = -1L
    private var lastHeadAdvanceMs = -1L

    fun recordWrite(bytes: Int, atMs: Long) {
        if (bytes == 0) {
            writeZeroCount++
            if (zeroSinceMs < 0L) zeroSinceMs = atMs
        } else if (bytes > 0) {
            endZeroStreak(atMs)
            lastWriteMs = atMs
            playbackEpochDataBytes += bytes.toLong()
        }
    }

    fun endZeroStreak(atMs: Long) {
        completedZeroMaxMs = zeroMaxMs(atMs)
        zeroSinceMs = -1L
    }

    fun zeroMaxMs(nowMs: Long): Long = maxOf(completedZeroMaxMs, currentZeroStreakMs(nowMs))

    fun zeroStreakMs(nowMs: Long): Long = currentZeroStreakMs(nowMs)

    fun pendingWriteStalled(nowMs: Long): Boolean =
        stoppedAtMs < 0L && currentZeroStreakMs(nowMs) >= ShellCallAudio.MAX_UPLINK_WRITE_STALL_MS

    fun lastWriteAgeMs(nowMs: Long): Long = if (lastWriteMs < 0L) -1L else observationTime(nowMs) - lastWriteMs

    fun recordPlaybackHead(rawFrames: Int, atMs: Long) {
        val frames = rawFrames.toLong() and 0xffff_ffffL
        if (frames != lastHeadFrames) lastHeadAdvanceMs = atMs
        lastHeadFrames = frames
        playbackHeadFrames = frames
    }

    fun headStalled(nowMs: Long): Boolean =
        playbackHeadFrames >= 0L && lastHeadAdvanceMs >= 0L && nowMs - lastHeadAdvanceMs >= ShellCallAudio.HEAD_STALL_MS &&
            (nowMs - lastWriteMs <= ShellCallAudio.HEAD_FLOW_MS || trackQueuedFrames() > 0L)

    fun trackQueuedFrames(): Long =
        if (playbackHeadFrames < 0L) -1L
        else (playbackEpochDataBytes / 2L + playbackPrimeFrames - playbackHeadFrames).coerceAtLeast(0L)

    fun resetPlaybackHead() {
        playbackHeadFrames = -1L
        lastHeadFrames = -1L
        lastHeadAdvanceMs = -1L
    }

    fun recordTrackFlush() {
        playbackEpoch++
        playbackEpochDataBytes = 0L
        playbackPrimeFrames = 0L
        resetPlaybackHead()
    }

    fun recordPrime(bytes: Int) { playbackPrimeFrames += bytes.toLong() / 2L }

    fun recordFlush(durationMs: Long) { flushMaxMs = maxOf(flushMaxMs, durationMs) }

    fun recordRebuild(droppedBytes: Long) {
        rebuildCount++
        rebuildDroppedBytes += droppedBytes
    }

    fun stop(atMs: Long) {
        endZeroStreak(atMs)
        stoppedAtMs = atMs
    }

    private fun observationTime(nowMs: Long) = stoppedAtMs.takeIf { it >= 0L } ?: nowMs

    private fun currentZeroStreakMs(nowMs: Long): Long = if (zeroSinceMs < 0L) 0L
        else observationTime(nowMs) - zeroSinceMs
}

internal class PlaybackRebuildPolicy(
    private val maxInWindow: Int = 3,
    private val windowMs: Long = 15_000,
    private val minIntervalMs: Long = 1_000,
) {
    private var lastRebuildAtMs = -1L
    private val recent = ArrayDeque<Long>()

    @Synchronized fun throttled(nowMs: Long): Boolean =
        lastRebuildAtMs >= 0L && nowMs - lastRebuildAtMs < minIntervalMs

    @Synchronized fun allow(nowMs: Long): Boolean {
        while (recent.isNotEmpty() && nowMs - recent.first() > windowMs) recent.removeFirst()
        if (recent.size >= maxInWindow) return false
        recent.addLast(nowMs)
        lastRebuildAtMs = nowMs
        return true
    }
}

internal class CaptureLivenessPolicy(
    private val loudPeak: Int = ShellCallAudio.CAPTURE_LOUD_PEAK,
    private val deadMs: Long = ShellCallAudio.CAPTURE_DEAD_MS,
    private val maxRebuilds: Int = ShellCallAudio.MAX_CAPTURE_REBUILDS,
    private val firstDeadMs: Long = ShellCallAudio.CAPTURE_FIRST_DEAD_MS,
) {
    var rebuilds = 0
        private set

    var quietPeak = 0
        private set
    private var quietSinceMs = -1L
    private var awaitingAlive = false

    fun observe(peak: Int, atMs: Long): Boolean {
        if (quietSinceMs < 0L) quietSinceMs = atMs
        if (peak < loudPeak) {
            quietPeak = maxOf(quietPeak, peak)
            return false
        }
        quietSinceMs = atMs
        quietPeak = 0
        val first = awaitingAlive
        awaitingAlive = false
        return first
    }

    fun quietMs(nowMs: Long): Long = if (quietSinceMs < 0L) 0L else (nowMs - quietSinceMs).coerceAtLeast(0L)

    fun shouldRebuild(nowMs: Long): Boolean {
        val window = if (rebuilds == 0) firstDeadMs else deadMs
        if (rebuilds >= maxRebuilds || quietSinceMs < 0L || nowMs - quietSinceMs < window) return false
        rebuilds++
        quietSinceMs = nowMs
        quietPeak = 0
        awaitingAlive = true
        return true
    }
}
