package com.shlok.ezer.discord

import android.content.Context
import com.shlok.ezer.channel.ChannelImagePolicy
import com.shlok.ezer.channel.PreparedInboundImage
import com.shlok.ezer.channel.RemoteImage
import com.shlok.ezer.channel.SavedChannelImage
import com.shlok.ezer.channel.StoredRemoteImages
import com.shlok.ezer.channel.prepareInboundImage
import com.shlok.ezer.channel.withInboundExtension
import com.shlok.ezer.core.cap.discord.DiscordApi
import com.shlok.ezer.core.cap.discord.DiscordAttachment
import com.shlok.ezer.core.cap.discord.DiscordMessage
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.workspace.SandboxTree
import com.shlok.ezer.core.workspace.WorkspaceFileGate
import java.io.File
import java.io.InputStream

interface DiscordImages {
    suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedDiscordImage>
    suspend fun verify(peer: ChannelPeer, image: Delivery.Image): Boolean
    suspend fun read(peer: ChannelPeer, image: Delivery.Image): ByteArray
}

typealias SavedDiscordImage = SavedChannelImage

fun DiscordMessage.imageAttachments(): List<DiscordAttachment> =
    ChannelImagePolicy.withQuoted(attachments.filter { it.isImage() }) {
        referencedMessage?.attachments.orEmpty().filter { it.isImage() }
    }

class StoredDiscordImages(private val remote: StoredRemoteImages) : DiscordImages {
    constructor(
        tempDir: File,
        workspace: (String) -> File,
        gate: WorkspaceFileGate,
        tree: SandboxTree,
        download: suspend (String, Long) -> ByteArray,
        maxDownloadBytes: () -> Long,
        room: (String) -> Boolean,
        openExport: (String) -> InputStream?,
        prepare: (ByteArray, String) -> PreparedInboundImage = ::prepareInboundImage,
    ) : this(StoredRemoteImages(tempDir, workspace, gate, tree, download, maxDownloadBytes, room, openExport, prepare))

    override suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedDiscordImage> {
        val prefix = "discord_${StoredRemoteImages.safeName(message.id, "unknown").take(32)}_"
        val images = message.imageAttachments().mapIndexed { index, att ->
            val file = StoredRemoteImages.safeName(att.filename, "img_$index.jpg").takeLast(64)
            RemoteImage(att.url.ifBlank { att.proxyUrl.orEmpty() }, att.contentType, att.filename) { ext ->
                prefix + withInboundExtension(file, ext)
            }
        }
        return remote.saveIncoming(images, peer, maxBytes)
    }

    override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = remote.verify(peer, image)
    override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = remote.read(peer, image)
}

internal fun androidDiscordImages(context: Context, api: DiscordApi, maxDownloadBytes: () -> Long): DiscordImages =
    StoredDiscordImages(
        StoredRemoteImages.android(context, "discord-images", { url, limit -> api.downloadAttachment(url, limit) }) {
            ChannelImagePolicy.byteLimit(maxDownloadBytes(), DiscordApi.MAX_DOWNLOAD_BYTES)
        },
    )
