package com.shlok.ezer.core.cap.phone

import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.Verb

internal object ShareAudio : ShareFileTool("phone_share_audio", "audio", "audio", "/workspace/out/audio/line.wav") {
    override val verb = Verb.ShareAudio
    override val label = "Share audio to app"
    override fun available(ctx: ToolContext) = ctx.phone.screen.canShareAudio
    override suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?) =
        ctx.phone.screen.shareAudio(packageName, path, text)
}
