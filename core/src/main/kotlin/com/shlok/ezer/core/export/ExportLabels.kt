package com.shlok.ezer.core.export

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ExportLabels(
    val user: String,
    val ezer: String,
    val steer: String,
    val answer: String,
    val toolSteps: String,
    val attachments: String,
    val screens: String,
    val files: String,
    val quote: String,
    val page: String,
    val exportedAt: String,
    val model: String,
    val unknown: String,
    val warnings: String,
    val truncated: (length: Int) -> String,
    val missingAsset: (file: String) -> String,
    val tooLarge: (file: String) -> String,
    val runRecordMissing: String,
    val unverified: (claim: String) -> String,
    val notDone: (task: String) -> String,
    val cancelled: String,
    val toolError: String,
    val step: (number: Int) -> String,
) {
    
    fun line(warning: ExportWarning): String = when (warning.code) {
        ExportWarning.Code.RunRecordMissing -> runRecordMissing
        ExportWarning.Code.AssetMissing, ExportWarning.Code.AssetUnreadable -> missingAsset(warning.detail)
        ExportWarning.Code.AssetTooLarge, ExportWarning.Code.AssetTotalTooLarge -> tooLarge(warning.detail)
        ExportWarning.Code.TimestampUnknown -> "$unknown: ${warning.detail}"
    }

    
    fun time(ms: Long): String = TIME.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

    companion object {
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

        
        val English = ExportLabels(
            user = "User", ezer = "Ezer", steer = "Message during the task", answer = "Answer",
            toolSteps = "Tool steps", attachments = "Attachments", screens = "Screenshots", files = "Files",
            quote = "Quoted", page = "From page", exportedAt = "Exported", model = "Model", unknown = "Unknown",
            warnings = "Warnings", truncated = { "truncated, original length $it" }, missingAsset = { "Missing: $it" }, tooLarge = { "Too large: $it" }, runRecordMissing = "Run record no longer available",
            unverified = { "Not verified: $it" }, notDone = { "Not done: $it" }, cancelled = "Cancelled", toolError = "Error",
            step = { "Step $it" },
        )
    }
}
