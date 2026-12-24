package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.model.ModelSwitches
import com.shlok.ezer.core.cap.transcribe.TranscribePort
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsModel

interface TaskVoiceAccess {
    fun isSttMigrated(context: Context): Boolean
    fun hasBatchSttModel(context: Context): Boolean
    fun legacyTranscribePort(
        context: Context,
        conversationId: String,
        readAudio: suspend (String) -> ByteArray,
    ): TranscribePort?
    fun migratedTranscribePort(
        context: Context,
        conversationId: String,
        readAudio: suspend (String) -> ByteArray,
        switches: ModelSwitches? = null,
    ): TranscribePort
    fun isTtsMigrated(context: Context): Boolean
    fun migratedTtsModel(
        context: Context,
        capabilitiesForProtocolName: (String) -> TtsCapabilities,
    ): Pair<TtsModel, TtsCapabilities>?
    suspend fun playTtsResponse(context: Context, bytes: ByteArray, mime: String)

    interface Owner {
        val taskVoiceAccess: TaskVoiceAccess
    }

    companion object {
        fun of(context: Context): TaskVoiceAccess =
            (context.applicationContext as? Owner)?.taskVoiceAccess
                ?: error("the Application (${context.applicationContext.javaClass.name}) must implement TaskVoiceAccess.Owner")
    }
}
