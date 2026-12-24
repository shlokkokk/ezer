package com.shlok.ezer.download

import com.shlok.ezer.voice.ondevice.VoicePackCatalog
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class DownloadUrlsTest {
    private val release = "https://github.com/shlokkokk/Ezer/releases/download/voice-models-v1/sensevoice-small-int8--tokens.txt"
    private val upstream = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt"

    
    @Test fun apkRulesUnchanged() {
        val official = "https://github.com/shlokkokk/Ezer/releases/download/v0.2.0/Ezer.apk"
        DownloadUrls.requireRelease(official, ".apk")
        DownloadUrls.requireRelease(official.replace(".apk", ".APK"), ".apk")
        for (url in listOf(
            "http://github.com/shlokkokk/Ezer/releases/download/v0.2.0/Ezer.apk",
            "https://github.com.evil.test/shlokkokk/Ezer/releases/download/v0.2.0/Ezer.apk",
            "https://github.com/other/Ezer/releases/download/v0.2.0/Ezer.apk",
            "https://github.com/shlokkokk/Ezer/releases/download/%2e%2e/%2E%2e/%2e%2e/%2e%2e/other/x.apk",
            "https://github.com/shlokkokk/Ezer/releases/download/v0.2.0/Ezer.zip",
            "https://user:pass@github.com/shlokkokk/Ezer/releases/download/v0.2.0/Ezer.apk",
            "https://github.com:8443/shlokkokk/Ezer/releases/download/v0.2.0/Ezer.apk",
            "https://huggingface.co/x/y/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/Ezer.apk",
            "https://proxy.example.test/$official",
        )) rejects { DownloadUrls.requireRelease(url, ".apk") }
    }

    @Test fun packAcceptsReleaseAndPublisher() {
        DownloadUrls.requirePack(release)
        DownloadUrls.requirePack(upstream)
    }

    
    @Test fun packAcceptsEveryBundledCatalogUrl() {
        val catalog = VoicePackCatalog.parse(com.shlok.ezer.core.RepoSources().findAsset("voice-models/catalog.json").readText()) { _, _ -> true }
        for (entry in catalog.packs) for (f in entry.files) {
            val r = catalog.releaseUrl(entry, f)
            DownloadUrls.requirePack(r)
            val u = catalog.upstreamUrl(entry, f)
            DownloadUrls.requirePack(u)
        }
    }

    @Test fun packRejectsOtherHostsAndUserinfo() {
        for (url in listOf(
            "https://evil.test/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt",
            "http://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt",
            "https://user@huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt",
            "https://user:pass@github.com/shlokkokk/Ezer/releases/download/voice-models-v1/x",
            "https://huggingface.co:8443/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt",
            "https://huggingface.co.evil.test/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc/base-tokens.txt",
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main/base-tokens.txt",
            "https://github.com/other/Ezer/releases/download/voice-models-v1/x",
            "https://raw.githubusercontent.com/openai/whisper/main/LICENSE",
            "https://proxy.example.test/$release",
            "https://proxy.example.test/$upstream",
        )) rejects { DownloadUrls.requirePack(url) }
    }

    private fun rejects(block: () -> Unit) {
        try {
            block()
            fail("expected rejection")
        } catch (_: IllegalArgumentException) {
        }
    }
}
