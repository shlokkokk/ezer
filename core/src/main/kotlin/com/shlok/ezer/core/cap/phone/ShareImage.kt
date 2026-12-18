package com.shlok.ezer.core.cap.phone

import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.Verb

internal object ShareImage : ShareFileTool("phone_share_image", "image", "image",
    "/workspace/out/images/cat.png or /workspace/inbox/photo.jpg") {
    override val verb = Verb.ShareImage
    override val label = "Share image to app"
    override fun available(ctx: ToolContext) = ctx.phone.screen.canShareImage
    override suspend fun share(ctx: ToolContext, packageName: String, path: String, text: String?) =
        ctx.phone.screen.shareImage(packageName, path, text)
}
