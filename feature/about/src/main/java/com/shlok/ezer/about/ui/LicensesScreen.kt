package com.shlok.ezer.about.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerCard
import com.shlok.ezer.ui.components.SubPage
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.about

object Licenses {
    data class Entry(val name: String, val license: String, val note: String)

    
    val GPL_SOURCE_OFFER: String get() = S.about.licensesGplSourceOffer

    val RUNTIME_NOTE: String get() = S.about.licensesRuntimeNote(version = "3.22")

    
    fun runtimePackages(json: String): List<Entry> =
        Json.parseToJsonElement(json).jsonObject.getValue("packages").jsonArray.map { e ->
            val o = e.jsonObject
            fun f(k: String) = o[k]?.jsonPrimitive?.content.orEmpty()
            Entry(f("name"), f("license"), S.about.licensesNoteVersion(version = f("version"), link = f("url")))
        }

    private const val ASF_2002 = "Copyright 2002-2025 The Apache Software Foundation."

    val ENTRIES: List<Entry> get() = listOf(
        Entry("Ezer", "Apache-2.0", S.about.licensesNoteEzer),
        Entry("PRoot", "GPL-2.0-or-later", S.about.licensesNoteProot(version = "5.4.0", source = GPL_SOURCE_OFFER)),
        Entry("talloc", "LGPL-3.0-or-later", S.about.licensesNoteTalloc(version = "2.4.3")),
        Entry("Apache Commons Compress", "Apache-2.0", S.about.licensesNoteCommonsCompress(copyright = ASF_2002)),
        Entry("Apache Commons Codec", "Apache-2.0", S.about.licensesNoteCompressDep(copyright = ASF_2002)),
        Entry("Apache Commons IO", "Apache-2.0", S.about.licensesNoteCompressDep(copyright = ASF_2002)),
        Entry("Apache Commons Lang", "Apache-2.0", S.about.licensesNoteCompressDep(copyright = "Copyright 2001-2025 The Apache Software Foundation.")),
        Entry("SnakeYAML Engine", "Apache-2.0", S.about.licensesNoteSnakeyaml(version = "2.10", link = "https://bitbucket.org/snakeyaml/snakeyaml-engine")),
        Entry(S.about.licensesNameKotlinStdlib, "Apache-2.0", S.about.licensesNoteKotlin(library = "kotlin-stdlib 2.5.0", annotations = "JetBrains annotations 23.0.0", link = "https://kotlinlang.org/")),
        Entry("kotlinx.coroutines", "Apache-2.0", S.about.licensesNoteVersion(version = "1.11.0", link = "https://github.com/Kotlin/kotlinx.coroutines")),
        Entry("kotlinx.serialization", "Apache-2.0", S.about.licensesNoteVersion(version = "1.10.0", link = "https://github.com/Kotlin/kotlinx.serialization")),
        Entry("OpenTelemetry", "Apache-2.0", S.about.licensesNoteOtel(link = "https://opentelemetry.io/")),
        Entry("Protocol Buffers", "BSD-3-Clause", S.about.licensesNoteProtobuf(link = "https://protobuf.dev/")),
        Entry("OkHttp", "Apache-2.0", S.about.licensesNoteOkhttp(version = "4.12.0", link = "https://square.github.io/okhttp/")),
        Entry("Okio", "Apache-2.0", S.about.licensesNoteOkio(version = "3.6.0", link = "https://github.com/square/okio/")),
        Entry(S.about.licensesNameAndroidx, "Apache-2.0", S.about.licensesNoteAndroidx(libraries = "Compose 1.13.1, Material3 1.5.0, Navigation 3 1.2.2, Activity 1.12.0, Lifecycle 2.10.0, Core 1.19.0, Window 1.5.0, WebKit 1.12.1", link = "https://developer.android.com/jetpack/androidx")),
        Entry(S.about.licensesNameGuava, "Apache-2.0", "listenablefuture 1.0. https://github.com/google/guava"),
        Entry("scrcpy", "Apache-2.0", S.about.licensesNoteScrcpy),
        Entry(S.about.licensesNameCalls, "Apache-2.0", S.about.licensesNoteCalls),
        Entry("Alpine Linux", S.about.licensesAlpineLicense, RUNTIME_NOTE),
        Entry("XZ for Java", "0BSD", S.about.licensesNoteXz(version = "1.10", link = "https://tukaani.org/xz/java.html")),
        Entry("ZXing", "Apache-2.0", S.about.licensesNoteZxing(version = "3.5.3", link = "https://github.com/zxing/zxing")),
        Entry("commonmark-java", "BSD-2-Clause", S.about.licensesNoteCommonmark(version = "0.30.1", copyright = "Copyright (c) 2015, Atlassian Pty Ltd. https://github.com/commonmark/commonmark-java")),
        Entry("jsoup", "MIT", S.about.licensesNoteJsoup(version = "1.18.3", copyright = "Copyright (c) 2009-2025 Jonathan Hedley. https://jsoup.org/")),
        Entry("xterm.js", "MIT", S.about.licensesNoteXterm(version = "5.5.0", addon = "@xterm/addon-fit 0.10.0", link = "https://github.com/xtermjs/xterm.js")),
        Entry("Shizuku API", "Apache-2.0", S.about.licensesNoteShizuku(version = "13.1.5", link = "https://github.com/RikkaApps/Shizuku-API")),
        Entry("Dagger / Hilt", "Apache-2.0", S.about.licensesNoteVersion(version = "2.61", link = "https://dagger.dev/hilt/")),
        Entry(S.about.licensesNameMcpLogos, "CC0 1.0", S.about.licensesNoteMcpLogos),
        Entry(S.about.licensesNameMcpLogosExtra, "MIT", S.about.licensesNoteLobe(version = "1.106.0", copyright = "Copyright (c) 2023 LobeHub. https://github.com/lobehub/lobe-icons")),
        Entry("sherpa-onnx", "Apache-2.0", S.about.licensesNoteSherpa(version = "2.0.3", link = "https://github.com/k2-fsa/sherpa-onnx")),
        Entry("sherpa-onnx keyword model (GigaSpeech, 3.3M)", "Apache-2.0", "Hears the wake-up phrase on the phone. https://github.com/k2-fsa/sherpa-onnx/releases/tag/kws-models"),
        Entry("Speech embedding (Google)", "Apache-2.0", "Hears the wake-up phrase in your voice, on the phone. https://github.com/dscripka/openWakeWord/releases/tag/v0.5.1"),
        Entry("Tesseract4Android", "Apache-2.0", "4.9.0 (Tesseract OCR, Leptonica, libpng, libjpeg); reads Arabic-script Uyghur on screen. https://github.com/adaptech-cz/Tesseract4Android"),
        Entry("ML Kit text recognition", "ML Kit Terms of Service", S.about.licensesNoteVersion(version = "16.0.1", link = "https://developers.google.com/ml-kit/terms")),
        Entry("tessdata_fast (uig)", "Apache-2.0", "Uyghur recognition data for Tesseract. https://github.com/tesseract-ocr/tessdata_fast"),
        Entry("ONNX Runtime", "MIT", S.about.licensesNoteOnnx(copyright = "Copyright (c) Microsoft Corporation. https://github.com/microsoft/onnxruntime")),
        Entry(S.about.licensesNameVoicePack(model = "SenseVoice Small"), "FunASR Model License 1.1", S.about.licensesNoteVoicePack(copyright = "FunAudioLLM (Alibaba Group Tongyi Lab). https://github.com/FunAudioLLM/SenseVoice")),
        Entry(S.about.licensesNameVoicePack(model = "Dolphin Small"), "Apache-2.0", S.about.licensesNoteVoicePack(copyright = "Copyright 2025 DataoceanAI. https://github.com/DataoceanAI/Dolphin")),
        Entry(S.about.licensesNameVoicePack(model = "Dolphin Base"), "Apache-2.0", S.about.licensesNoteVoicePack(copyright = "Copyright 2025 DataoceanAI. https://github.com/DataoceanAI/Dolphin")),
        Entry(S.about.licensesNameVoicePack(model = "Whisper"), "MIT", S.about.licensesNoteVoicePack(copyright = "Copyright (c) 2022 OpenAI. https://github.com/openai/whisper")),
        Entry(S.about.licensesNameTailscale, "BSD-3-Clause", S.about.licensesNoteTailscale(copyright = "v1.106.4. Copyright (c) 2020 Tailscale Inc & contributors. https://github.com/tailscale/tailscale")),
        Entry("models.dev", "MIT", S.about.licensesNoteModelsDev(copyright = "Copyright (c) 2025 models.dev. https://models.dev")),
        Entry("Lobe Icons", "MIT", S.about.licensesNoteLobeIcons(copyright = "Copyright (c) 2023 LobeHub. https://github.com/lobehub/lobe-icons")),
    )
}

@Composable
fun LicensesScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val licenseText = remember {
        runCatching { context.assets.open(LICENSE_ASSET).use { it.readBytes().decodeToString() } }.getOrDefault("")
    }
    val runtime = remember {
        runCatching { context.assets.open("runtime/packages.json").use { Licenses.runtimePackages(it.readBytes().decodeToString()) } }
            .getOrDefault(emptyList())
    }
    val thirdParty = Licenses.ENTRIES.filter { it.name != "Ezer" } + runtime
    SubPage(AboutCopy.LICENSE_TITLE, onBack) {
        if (licenseText.isNotEmpty()) {
            EzerCard(Modifier.padding(bottom = 12.dp).testTag("license-text")) {
                Text(
                    licenseText.trimEnd(), Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 16.dp),
                    style = EzerType.Micro.copy(fontFamily = FontFamily.Monospace),
                    color = EzerTheme.colors.ink2,
                )
            }
        }
        GroupLabel(S.about.licensesThirdParty(count = thirdParty.size))
        GroupCard(note = S.about.licensesFooter) {
            thirdParty.forEachIndexed { i, e ->
                Column {
                    ListRow(null, e.name, e.license, first = i == 0)
                    Text(e.note, Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 12.dp), style = EzerType.Hint, color = EzerTheme.colors.ink2)
                }
            }
        }
    }
}

private const val LICENSE_ASSET = "licenses/Apache-2.0.txt"
