package com.shlok.ezer.backup

import android.content.Context
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile

enum class StorageItem { CONVERSATIONS, RUNS, WORKSPACES, SANDBOX, VOICE_PACKS, MINI_APPS, WEBVIEW, TRACES, CACHE,
    
    OTHER }

data class StorageEntry(val item: StorageItem, val bytes: Long)

object StorageUsage {
    
    fun dirs(context: Context): Map<StorageItem, List<File>> {
        val files = context.filesDir
        val data = context.dataDir
        return mapOf(
            StorageItem.CONVERSATIONS to listOf(File(files, "conversations")),
            StorageItem.RUNS to listOfNotNull(File(files, "runs"), context.getExternalFilesDir(null)?.let { File(it, "runs") }),
            StorageItem.WORKSPACES to listOf(File(files, "sandbox/work")),
            StorageItem.SANDBOX to listOf(File(files, "sandbox/rootfs")),
            StorageItem.VOICE_PACKS to listOf(File(files, VoiceModelEnvironment.VOICE_PACK_DIR)),
            StorageItem.MINI_APPS to listOf(File(files, "miniapps")),
            StorageItem.WEBVIEW to data.listFiles { f -> f.name.startsWith("app_webview") }.orEmpty().toList(),
            StorageItem.TRACES to listOf(File(context.noBackupFilesDir, "harness-traces")),
            StorageItem.CACHE to listOfNotNull(context.cacheDir, context.externalCacheDir),
        )
    }

    
    fun roots(context: Context): List<File> =
        listOfNotNull(context.dataDir, context.getExternalFilesDir(null)?.parentFile)

    
    fun measure(dirs: Map<StorageItem, List<File>>, roots: List<File> = emptyList()): List<StorageEntry> {
        val listed = dirs.map { (item, list) -> StorageEntry(item, list.sumOf { treeBytes(it.toPath()) }) }
        val other = if (roots.isEmpty()) emptyList()
        else listOf(StorageEntry(StorageItem.OTHER, (roots.sumOf { treeBytes(it.toPath()) } - listed.sumOf { it.bytes }).coerceAtLeast(0)))
        return (listed + other).sortedByDescending { it.bytes }
    }

    
    fun shown(entries: List<StorageEntry>, showTraces: Boolean): List<StorageEntry> {
        val folded = setOfNotNull(StorageItem.CACHE, StorageItem.TRACES.takeUnless { showTraces })
        val other = entries.filter { it.item == StorageItem.OTHER || it.item in folded }.sumOf { it.bytes }
        return (entries.filter { it.item != StorageItem.OTHER && it.item !in folded } + StorageEntry(StorageItem.OTHER, other))
            .filter { it.bytes > 0 }
            .sortedByDescending { it.bytes }
    }

    
    fun treeBytes(root: Path): Long = when {
        root.isRegularFile(LinkOption.NOFOLLOW_LINKS) -> runCatching { Files.size(root) }.getOrDefault(0L)
        root.isDirectory(LinkOption.NOFOLLOW_LINKS) -> root.toFile().listFiles().orEmpty().sumOf { treeBytes(it.toPath()) }
        else -> 0L
    }
}
