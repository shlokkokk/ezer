package com.shlok.ezer.chat.ui

import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.named

internal fun stopTaskQuestion(task: String) =
    Question(S.chat.stopTaskTitle, S.chat.stopTaskBody(task = task.named()), S.chat.stopTaskYes)

internal fun stopAllQuestion() = Question(S.chat.stopAllTitle, S.chat.stopAllBody, S.chat.stopAllYes)
