package com.shlok.ezer.core.engine.assembly

import com.shlok.ezer.core.engine.channels.ChannelOwnerPort
import com.shlok.ezer.core.engine.phone.AppPacing
import com.shlok.ezer.core.engine.phonedata.PhoneDataPort
import com.shlok.ezer.core.engine.root.RootPort
import com.shlok.ezer.core.engine.root.RootRun
import kotlin.random.Random
import kotlinx.serialization.json.JsonObject
import com.shlok.ezer.core.engine.channels.ChannelOwnerPort as EngineChannelPort
import com.shlok.ezer.core.engine.channels.ChannelOwnerResult as EngineChannelResult
import com.shlok.ezer.core.engine.root.RootPort as EngineRootPort
import com.shlok.ezer.core.engine.root.RootRun as EngineRootRun
import com.shlok.ezer.core.engine.phonedata.PhoneDataPort as EnginePhoneDataPort
import com.shlok.ezer.core.engine.phone.AppPacing as PhonePacing

// The app gives its parts in the types it always had. Here they are put into those of the engine.

internal fun ChannelOwnerPort.forEngine(): EngineChannelPort = object : EngineChannelPort {
    override fun channels() = this@forEngine.channels()
    override suspend fun send(text: String, channel: String?) =
        this@forEngine.send(text, channel).let { EngineChannelResult(EngineChannelResult.Status.valueOf(it.status.name), it.message) }
}

internal fun RootPort.forEngine(): EngineRootPort = object : EngineRootPort {
    override suspend fun run(command: String, timeoutMs: Long): EngineRootRun = when (val r = this@forEngine.run(command, timeoutMs)) {
        is RootRun.Done -> EngineRootRun.Done(r.exitCode, r.timedOut, r.stdout, r.stderr, r.droppedBytes, r.durationMs)
        RootRun.Denied -> EngineRootRun.Denied
        RootRun.NoAnswer -> EngineRootRun.NoAnswer
        RootRun.Unavailable -> EngineRootRun.Unavailable
    }
}

internal fun PhoneDataPort.forEngine(): EnginePhoneDataPort = object : EnginePhoneDataPort {
    override suspend fun read(kind: String, args: JsonObject) = this@forEngine.read(kind, args)
    override suspend fun write(kind: String, args: JsonObject) = this@forEngine.write(kind, args)
    override suspend fun sendSms(to: String, text: String, sim: String?) = this@forEngine.sendSms(to, text, sim)
}

/** How fast Ezer works in an app, from the user's settings. */
internal fun AppPacing.forScreen(): PhonePacing {
    fun AppPacing.Limits.forScreen() = PhonePacing.Limits(sameScreenMs, newScreenMs, readMsPerChar, maxReadMs, pauseChance, pauseMs, maxDwellMs, idleScroll)
    return PhonePacing(if (paced) Random.Default else null, limits.forScreen(), careful.forScreen(), screenCap)
}
