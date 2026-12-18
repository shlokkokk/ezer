package com.shlok.ezer.slack

import android.content.Context
import com.shlok.ezer.channel.ChannelImagePolicy
import com.shlok.ezer.channel.PreparedInboundImage
import com.shlok.ezer.channel.RemoteImage
import com.shlok.ezer.channel.SavedChannelImage
import com.shlok.ezer.channel.StoredRemoteImages
import com.shlok.ezer.channel.prepareInboundImage
import com.shlok.ezer.channel.withInboundExtension
import com.shlok.ezer.core.cap.slack.SlackApi
import com.shlok.ezer.core.cap.slack.SlackMessage
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.workspace.SandboxTree
import com.shlok.ezer.core.workspace.WorkspaceFileGate
import java.io.File
import java.io.InputStream

interface SlackImages {
    suspend fun saveIncoming(botToken: String, message: SlackMessage, peer: ChannelPeer, maxBytes: Long): List<SavedSlackImage>
    suspend fun verify(peer: ChannelPeer, image: Delivery.Image): Boolean
    suspend fun read(peer: ChannelPeer, image: Delivery.Image): ByteArray
}

typealias SavedSlackImage = SavedChannelImage

class StoredSlackImages(
    private val remote: StoredRemoteImages,
    private val download: suspend (String, String, Long) -> ByteArray,
) : SlackImages {
    constructor(
        tempDir: File,
        workspace: (String) -> File,
        gate: WorkspaceFileGate,
        tree: SandboxTree,
        download: suspend (String, String, Long) -> ByteArray,
        maxDownloadBytes: () -> Long,
        room: (String) -> Boolean,
        openExport: (String) -> InputStream?,
        prepare: (ByteArray, String) -> PreparedInboundImage = ::prepareInboundImage,
    ) : this(
        StoredRemoteImages(tempDir, workspace, gate, tree, { _, _ -> error("Slack downloads need a token") },
            maxDownloadBytes, room, openExport, prepare),
        download,
    )

    override suspend fun saveIncoming(botToken: String, message: SlackMessage, peer: ChannelPeer, maxBytes: Long): List<SavedSlackImage> {
        val images = message.files.filter { it.isImage() }.mapIndexed { index, f ->
            val prefix = StoredRemoteImages.safeName(f.id.ifBlank { index.toString() }, "file").take(32)
            val clean = StoredRemoteImages.safeName(f.name, "img.jpg")
            val room = (64 - prefix.length - 1).coerceAtLeast(1)
            val url = f.urlPrivateDownload?.takeIf { it.isNotBlank() } ?: f.urlPrivate.orEmpty()
            RemoteImage(url, f.mimetype, f.name) { ext -> "slack_" + withInboundExtension("${prefix}_${clean.takeLast(room)}", ext) }
        }
        return remote.saveIncoming(images, peer, maxBytes) { url, limit -> download(botToken, url, limit) }
    }

    override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = remote.verify(peer, image)
    override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = remote.read(peer, image)
}

internal fun androidSlackImages(context: Context, api: SlackApi, maxDownloadBytes: () -> Long): SlackImages =
    StoredSlackImages(
        StoredRemoteImages.android(context, "slack-images", { _, _ -> error("Slack downloads need a token") }) {
            ChannelImagePolicy.byteLimit(maxDownloadBytes(), SlackApi.MAX_DOWNLOAD_BYTES)
        },
    ) { token, url, limit -> api.downloadPrivateFile(token, url, limit) }
