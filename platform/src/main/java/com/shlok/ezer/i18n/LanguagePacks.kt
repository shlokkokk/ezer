package com.shlok.ezer.i18n

import android.app.LocaleConfig
import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import com.shlok.ezer.core.translate.EnglishLine
import com.shlok.ezer.core.translate.LanguagePack
import com.shlok.ezer.core.translate.PackCheck
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.StringsSnapshot
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The language packs on this phone. A pack is a file the user may see, send and get from others, so it is checked again every
 * time it changes. What passed is kept in [checked], which is quick to read: the first page is in the right language at once.
 */
class LanguagePacks(
    private val folder: File,
    private val checked: File,
    private val appVersion: String,
    /** Packs that come with the app, by language. One of the user's own for the same language is used instead. */
    private val shipped: Map<String, () -> String> = emptyMap(),
    private val readEnglish: () -> List<EnglishLine>,
) {
    /** Every English text of the app, by id. About 5,000, so only read when something is translated or checked. */
    val english: Map<String, EnglishLine> by lazy { readEnglish().associateBy { it.id } }

    private val known = MutableStateFlow(tags())
    val installed: StateFlow<List<String>> = known.asStateFlow()

    private fun tags(): List<String> = (shipped.keys + own()).distinct().sorted()

    /** Whether there is a file to delete, or only the pack of the app. */
    fun isOwn(tag: String): Boolean = file(tag).isFile

    private fun own(): List<String> = folder.list().orEmpty().filter { it.endsWith(END) }.map { it.removeSuffix(END) }.filter { LanguagePack.tag(it) == it }

    private fun file(tag: String): File {
        require(LanguagePack.tag(tag) == tag) { "not a language: $tag" }
        return File(folder, tag + END)
    }

    fun read(tag: String): LanguagePack? {
        val own = file(tag).takeIf { it.isFile && it.length() <= LanguagePack.MAX_BYTES }?.readText()
        return (own ?: shipped[tag]?.invoke())?.let(LanguagePack::read)?.takeIf { it.lang == tag }
    }

    @Synchronized fun save(pack: LanguagePack): Boolean {
        folder.mkdirs()
        return AtomicFiles.write(file(pack.lang), pack.write(), durable = true).also { known.value = tags() }
    }

    @Synchronized fun delete(tag: String) {
        file(tag).delete()
        checkedFile(tag).delete()
        known.value = tags()
    }

    /** The pack for [locale]: the same language and region, or else any region of that language. */
    fun tagFor(locale: Locale): String? {
        if (locale.language == Locale.ENGLISH.language) return null
        val tags = known.value
        return tags.firstOrNull { it == locale.toLanguageTag() } ?: tags.firstOrNull {
            val pack = Locale.forLanguageTag(it)
            AppLanguage.modernCode(pack.language) == AppLanguage.modernCode(locale.language) && (pack.script.isEmpty() || locale.script.isEmpty() || pack.script == locale.script)
        }
    }

    /** Lines that were checked before for this version of the app and this state of the pack, or null. Quick. */
    fun quick(tag: String): Map<String, String>? {
        val kept = checkedFile(tag).takeIf { it.isFile } ?: return null
        return runCatching {
            DataInputStream(kept.inputStream().buffered()).use { input ->
                if (input.readUTF() != stamp(tag)) return null
                buildMap { repeat(input.readInt()) { put(input.readUTF(), input.readUTF()) } }
            }
        }.getOrNull()
    }

    /** Checks every line. Takes a moment on a phone, so not on the main thread. Null when there is no such pack. */
    @Synchronized fun check(tag: String): Map<String, String>? {
        val before = stamp(tag)
        val lines = PackCheck.usable(read(tag) ?: return null, english)
        val target = checkedFile(tag)
        runCatching {
            target.parentFile?.mkdirs()
            val temp = AtomicFiles.tempFor(target)
            DataOutputStream(temp.outputStream().buffered()).use { out ->
                out.writeUTF(before)
                out.writeInt(lines.size)
                lines.forEach { (id, text) -> out.writeUTF(id); out.writeUTF(text) }
            }
            check(temp.renameTo(target))
        }.onFailure { EzerLog.w(TAG, "the checked texts could not be kept", it) }
        return lines
    }

    private fun checkedFile(tag: String) = File(checked, "$tag.bin")

    private fun stamp(tag: String) = file(tag).let { "$appVersion ${it.lastModified()} ${it.length()}" }

    companion object {
        private const val TAG = "EzerLanguage"
        private const val END = ".json"
        const val FOLDER = "language-packs"

        @Volatile private var made: LanguagePacks? = null

        fun of(context: Context): LanguagePacks = made ?: synchronized(this) {
            made ?: context.applicationContext.let { app ->
                val installed = app.packageManager.getPackageInfo(app.packageName, 0)
                LanguagePacks(File(app.filesDir, FOLDER), File(app.cacheDir, "language"), "${installed.versionName} ${installed.lastUpdateTime}", shipped(app)) {
                    app.assets.list(TEXTS).orEmpty().sorted().flatMap { name ->
                        EnglishLine.read(name.removeSuffix(END), app.assets.open("$TEXTS/$name").use { it.readBytes().toString(Charsets.UTF_8) })
                    }
                }
            }.also { made = it }
        }

        private const val TEXTS = "texts"
        private const val SHIPPED = "languages"

        private fun shipped(app: Context): Map<String, () -> String> = app.assets.list(SHIPPED).orEmpty().filter { it.endsWith(END) }
            .associate { name -> name.removeSuffix(END) to { app.assets.open("$SHIPPED/$name").use { it.readBytes().toString(Charsets.UTF_8) } } }

        /** Shows the texts in the language that is chosen now. True when that still needs [show], which takes a moment. */
        fun showQuick(context: Context): Boolean {
            val packs = of(context)
            val tag = packs.tagFor(AppLanguage.wantedLocale(context))
            if (tag == null) {
                use(null, emptyMap())
                return false
            }
            val lines = packs.quick(tag) ?: return true
            use(tag, lines)
            return false
        }

        /** Like [showQuick], and checks the pack first when that is needed. Not on the main thread. */
        fun show(context: Context) {
            if (!showQuick(context)) return
            val packs = of(context)
            val tag = packs.tagFor(AppLanguage.wantedLocale(context)) ?: return
            val lines = packs.check(tag).orEmpty()
            // The user may have chosen another language while this ran.
            if (packs.tagFor(AppLanguage.wantedLocale(context)) == tag) use(tag, lines)
        }

        /** All texts change at once, or none does. */
        private fun use(tag: String?, lines: Map<String, String>) {
            val next = if (tag == null || lines.isEmpty()) StringsSnapshot(Locale.ENGLISH) else StringsSnapshot(Locale.forLanguageTag(tag), lines)
            if (!next.sameAs(Strings.current)) Strings.use(next)
        }

        /** Lets Android's own "App languages" page offer the packs of this phone too (Android 14 and later). */
        fun tellAndroid(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
            val tags = listOf("en") + of(context).installed.value
            runCatching {
                context.getSystemService(LocaleManager::class.java).overrideLocaleConfig = LocaleConfig(LocaleList.forLanguageTags(tags.joinToString(",")))
            }.onFailure { EzerLog.w(TAG, "Android was not told about the languages", it) }
        }
    }
}
