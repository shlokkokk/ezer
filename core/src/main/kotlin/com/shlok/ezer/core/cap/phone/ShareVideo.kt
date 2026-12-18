package com.shlok.ezer.core.cap.phone

import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.Verb

internal object ShareVideo : ShareFileTool("phone_share_video", "video", "video", "/workspace/out/video/clip.mp4") {
    override val verb = Verb.ShareVideo
    override val label = "Share video to app"
    override fun available(ctx: ToolContext) = ctx.phone.screen.canShareVideo
    override suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?) =
        ctx.phone.screen.shareVideo(packageName, path, text)
}
