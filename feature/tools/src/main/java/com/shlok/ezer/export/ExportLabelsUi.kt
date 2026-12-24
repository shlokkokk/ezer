package com.shlok.ezer.export

import android.content.Context
import com.shlok.ezer.core.export.ExportLabels
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.tools

object ExportLabelsUi {
    fun of(context: Context) = ExportLabels(
        user = S.tools.exportLabelUser,
        ezer = S.tools.exportLabelEzer,
        steer = S.tools.exportLabelSteer,
        answer = S.tools.exportLabelAnswer,
        toolSteps = S.tools.exportLabelToolSteps,
        attachments = S.tools.exportLabelAttachments,
        screens = S.tools.exportLabelScreens,
        files = S.tools.exportLabelFiles,
        quote = S.tools.exportLabelQuote,
        page = S.tools.exportLabelPage,
        exportedAt = S.tools.exportLabelExported,
        model = S.tools.exportLabelModel,
        unknown = S.tools.exportLabelUnknown,
        warnings = S.tools.exportLabelWarnings,
        truncated = { S.tools.exportLabelTruncated(length = it) },
        missingAsset = { S.tools.exportLabelMissingAsset(file = it) },
        tooLarge = { S.tools.exportLabelTooLarge(file = it) },
        runRecordMissing = S.tools.exportLabelRunRecordMissing,
        unverified = { S.tools.exportLabelUnverified(claim = it) },
        notDone = { S.tools.exportLabelNotDone(task = it) },
        cancelled = S.tools.exportLabelCancelled,
        toolError = S.tools.exportLabelToolError,
        step = { S.tools.exportLabelStep(number = it) },
    )
}
