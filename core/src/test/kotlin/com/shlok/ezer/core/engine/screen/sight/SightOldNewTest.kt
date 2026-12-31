package com.shlok.ezer.core.engine.screen.sight

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.vision.ImageOps
import com.shlok.ezer.core.screen.vision.JvmTestImageOps
import com.shlok.ezer.core.tool.FakeScreen
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.screen.vision.LocateRegistry as OldRegistry
import com.shlok.ezer.core.screen.vision.LocateResult as OldResult
import com.shlok.ezer.core.screen.vision.Locator as OldLocator
import com.shlok.ezer.core.screen.vision.ModelImage as OldModelImage
import com.shlok.ezer.core.screen.vision.ScreenUnavailable as OldUnavailable
import com.shlok.ezer.core.screen.vision.VisionService as OldVision

class SightOldNewTest {
    private val r = Random(5)
    private val family = ScreenFamily("phone", "p")
    private val ops = JvmTestImageOps
    private val lightBelow = ops.encode(100, 200) { _, y -> if (y < 100) 200 else 30 }
    private val lightAbove = ops.encode(100, 200) { _, y -> if (y < 100) 30 else 200 }
    private val black = ops.encode(100, 200) { _, _ -> 0 }
    private val labels = listOf("WLAN", "wl an", "WLAN on", "Bluetooth", "", " ", "B")

    @After fun reset() { OldModelImage.installed = null; ModelImage.installed = null }

    /** What a screen does, step by step, the same for both. */
    private class Plan(val looks: List<ScreenSnapshot?>, val pictures: List<ByteArray?>, val secure: List<Boolean>)

    private class Screen(plan: Plan) : ScreenPort by FakeScreen() {
        private val looks = ArrayDeque(plan.looks); private val pictures = ArrayDeque(plan.pictures); private val secure = ArrayDeque(plan.secure)
        private fun <T> ArrayDeque<T>.next() = if (size > 1) removeFirst() else first()
        override suspend fun peek() = looks.next() ?: throw IllegalStateException("unreadable")
        override suspend fun screenshotPng() = pictures.next()
        override suspend fun isProtected() = secure.next()
    }

    private fun box(): List<Int> { val x = r.nextInt(0, 900); val y = r.nextInt(0, 900); return listOf(x, y, r.nextInt(x, 1001), r.nextInt(y, 1001)) }

    private fun near(b: List<Int>) = b.map { (it + r.nextInt(-60, 60)).coerceIn(0, 999) }

    private fun reply(b: List<Int>): String {
        val seen = labels.random(r)
        return when (r.nextInt(14)) {
            0 -> "null"
            1 -> "```json\n[${b.joinToString()}]\n```"
            2 -> "Yes"
            3 -> "{\"bbox_2d\":[${b.joinToString()}]}"
            4 -> "[0.1, 0.2, 0.9, 0.9]"
            else -> "{\"bbox_2d\": [${b.joinToString()}], \"seen\": \"$seen\"}"
        }
    }

    private fun answers(b: List<Int>): List<Any> = List(6) {
        when {
            r.nextInt(12) == 0 -> ModelError.Server(500)
            it % 2 == 1 -> ModelReply(listOf(Part.Text(listOf("Yes", "yes.", "Yes", "Yes", "no", reply(b)).random(r))), StopReason.EndTurn, null)
            else -> ModelReply(listOf(Part.Text(reply(if (r.nextInt(3) == 0) near(b) else b))), StopReason.EndTurn, null)
        }
    }

    private fun screen(b: List<Int>): ScreenSnapshot {
        val some = List(r.nextInt(4)) { i ->
            UiElement("@e$i", listOf("button", "text").random(r), labels.random(r), 0, 0, listOf(near(b), near(b), box().map { it.coerceAtMost(999) }, listOf(0, 0, 999, 999)).random(r), listOf(null, "a:id/WLAN", "wlan").random(r), r.nextBoolean(), r.nextInt(5) == 0, false, longClickable = r.nextInt(5) == 0)
        }
        // As in a real tree: what holds others comes first.
        .sortedByDescending { (it.bounds[2] - it.bounds[0]) * (it.bounds[3] - it.bounds[1]) }
        val many = if (r.nextBoolean()) emptyList() else List(8) { UiElement("@m$it", "text", "Setting $it", 0, 0, listOf(0, 990 + it, 5, 991 + it), null, r.nextBoolean(), false, false) }
        return ScreenSnapshot("s", "a.b", some + many, 1000, 2000)
    }

    private fun texts(m: FakeModel) = m.requests.map { q -> listOf(q.single().author.toString()) + q.single().parts.map { if (it is Part.Text) it.text else (it as Part.Image).pngBase64.hashCode().toString() } }

    private fun show(x: Any?): String = when (x) {
        is OldResult.Found -> "${x.ref} ${x.snapshotId.take(4)} ${x.x},${x.y} ${x.box?.toList()} ${x.seen} ${x.source} ${x.note} ${x.unverified}"
        is LocateResult.Found -> "${x.ref} ${x.snapshotId.take(4)} ${x.x},${x.y} ${x.box?.toList()} ${x.seen} ${x.source} ${x.note} ${x.unverified}"
        is OldUnavailable -> "${x.reason} ${x.message}"
        is ScreenUnavailable -> "${x.reason} ${x.message}"
        is ModelError -> "$x"
        else -> "$x"
    }

    @Test fun placesAreFoundAsBefore() = runBlocking {
        val kinds = HashMap<String, Int>(); var spared = 0
        repeat(30_000) {
            val b = box(); val s = screen(b)
            val text = if (r.nextBoolean()) labels.filter { it.isNotBlank() }.random(r) else null
            // Without a label the old one took a picture it did not use, so its steps are others.
            val calm = r.nextInt(3) > 0 || text == null
            val looks = if (calm) listOf(s) else List(1) { if (r.nextInt(8) == 0) null else screen(b).copy(hasWindow = r.nextInt(6) > 0, packageName = "a.b".takeIf { r.nextBoolean() }, captureError = listOf(null, null, "display_capture_unavailable", "x").random(r)) }
            val pictures = if (calm) listOf(lightBelow) else listOf(listOf(lightBelow, lightBelow, lightAbove, black, null).random(r))
            val plan = Plan(looks, pictures, if (calm) listOf(false) else List(4) { r.nextInt(12) == 0 })
            val replies = answers(b); val verified = r.nextBoolean()
            val oldModel = FakeModel(*replies.toTypedArray(), groundingVerified = verified); val newModel = FakeModel(*replies.toTypedArray(), groundingVerified = verified)
            val oldPlaces = OldRegistry(); val newPlaces = LocateRegistry()
            val old = OldLocator(Screen(plan), OldVision(oldModel, ops), oldPlaces, family); val new = Locator(Screen(plan), VisionService(newModel, ops), newPlaces, family)
            val (a, c) = if (it % 8 == 0) runCatching { old.describe("go on") }.let { x -> x.getOrNull() ?: x.exceptionOrNull() } to runCatching { new.describe("go on") }.let { x -> x.getOrNull() ?: x.exceptionOrNull() } else old.locate("the row", text) to new.locate("the row", text)
            // Where the whole page has the label too, the old one took the page and pressed its middle.
            fun plain(x: String?) = x.orEmpty().filterNot(Char::isWhitespace).lowercase()
            if (text != null && looks.last()?.elements.orEmpty().any { e -> (e.bounds[2] - e.bounds[0]) * (e.bounds[3] - e.bounds[1]) >= 499_000 && plain(text) in setOf(plain(e.name), plain(e.resourceId)) }) return@repeat
            val case = "${com.shlok.ezer.core.engine.screen.TreeAdequacy.ofTree(looks.last() ?: s)} ${looks.last()?.hasWindow} ${looks.last()?.captureError} ${looks.last()?.packageName} found=${show(c)} old=${show(a)}\ntext=$text verified=$verified calm=$calm box=$b\n${(looks.last() ?: s).elements.filter { e -> e.ref[1] == 'e' }.joinToString("\n") { e -> "${e.role} '${e.name}' ${e.bounds} ${e.resourceId} ${if (e.clickable) "C" else ""}${if (e.editable) "E" else ""}${if (e.longClickable) "L" else ""}" }}\n${s.elements.size}\n${replies.joinToString("\n") { x -> if (x is ModelReply) (x.parts[0] as Part.Text).text else "$x" }}\n"
            // The old one asked again also when there was nothing to compare the answer with.
            if (c is LocateResult.NotFound && c.reason == "unverified_grounding" && texts(oldModel).size > texts(newModel).size && texts(oldModel).take(texts(newModel).size) == texts(newModel)) { spared++; return@repeat }
            assertEquals(case, show(a), show(c)); 
            assertEquals(case, texts(oldModel), texts(newModel)); assertEquals(oldModel.system, newModel.system)
            if (a is OldResult.Found && c is LocateResult.Found) assertEquals(oldPlaces.get(a.ref, a.snapshotId).toString(), newPlaces.get(c.ref, c.snapshotId).toString())
            kinds.merge(if (c is LocateResult.Found) c.source + c.unverified else show(c).take(30), 1, Int::plus)
        }
        assertTrue("$kinds $spared", kinds.size > 9 && spared < 3_000)
    }

    @Test fun aPageWithTheLabelOfSomethingOnItIsNotMeant() = runBlocking {
        fun element(ref: String, b: List<Int>) = UiElement(ref, "text", "WLAN", 0, 0, b, null, true, false, false)
        val page = element("@e1", listOf(0, 0, 999, 999)); val row = element("@e2", listOf(0, 100, 999, 160))
        suspend fun find(vararg e: UiElement) = Locator(Screen(Plan(listOf(ScreenSnapshot("s", "a.b", e.toList(), 1000, 2000)), listOf(lightBelow), listOf(false))), VisionService(FakeModel(), ops), LocateRegistry(), family).locate("the row", "WLAN") as LocateResult.Found
        assertEquals(130, find(page, row).y); assertEquals(500, find(page).y)
    }

    /** The old one checked a new picture with what had stood on the screen before, or with nothing. */
    @Test fun aPictureIsCheckedWithWhatStandsOnIt() = runBlocking {
        fun shows(name: String) = ScreenSnapshot("s", "a.b", listOf(UiElement("@e1", "text", name, 0, 0, listOf(100, 100, 200, 200), null, false, false, false)), 1000, 2000)
        val m = FakeModel(ModelReply(listOf(Part.Text("[100,100,200,200]")), StopReason.EndTurn, null))
        val found = Locator(Screen(Plan(listOf(shows("Loading"), shows("Bluetooth")), listOf(lightBelow, lightAbove), listOf(false))), VisionService(m, ops), LocateRegistry(), family).locate("the row", "WLAN") as LocateResult.NotFound
        assertEquals("name_mismatch", found.reason); assertTrue(found.message, "Bluetooth" in found.message)
    }

    @Test fun numbersInTheTextOfAnElementAreNoBox() = runBlocking {
        val m = FakeModel(*listOf("{\"bbox_2d\":[100,100,200,200],\"seen\":\"Set [1, 2, 3, 4]\"}", "Yes").map { ModelReply(listOf(Part.Text(it)), StopReason.EndTurn, null) }.toTypedArray())
        val found = Locator(Screen(Plan(listOf(ScreenSnapshot("s", "a.b", emptyList(), 1000, 2000)), listOf(lightBelow), listOf(false))), VisionService(m, ops), LocateRegistry(), family).locate("the set", null) as LocateResult.Found
        assertEquals("Set [1, 2, 3, 4]", found.seen)
    }

    @Test fun onlyTheLastPlacesAreKnown() {
        val places = LocateRegistry(2)
        val put = List(3) { places.put(it, it, it.toLong()) }
        assertNull(places.get(put[0].first, put[0].second)); assertEquals(Point(2, 2) to 2L, places.get(put[2].first, put[2].second)); assertNull(places.get(put[2].first, put[1].second))
        assertEquals("@v3", put[2].first); assertTrue(places.has("@v2"))
        places.clear(); assertTrue(!places.has("@v3")); assertEquals("@v4", places.put(0, 0, 0).first)
        assertNotNull(places.get("@v4", places.put(0, 0, 0).second.let { places.put(1, 1, 1); it }) ?: Unit)
    }

    @Test fun picturesGoOutAsBefore() {
        val broken = object : ImageOps by ops { override fun toJpeg(img: ByteArray, maxSide: Int, quality: Int): ByteArray = throw IllegalArgumentException("no") }
        val noSize = object : ImageOps by ops { override fun size(img: ByteArray): Pair<Int, Int> = throw IllegalArgumentException("no") }
        val heads = listOf("GIF89a", "GIF8", "GIF", "RIFF0000WEBPVP8 ", "RIFF0000WEB", "\u00ff\u00d8\u00ff", "\u00ff\u00d8", "\u0089PNG\r\n\u001a\n\u0000\u0000\u0000\rIHDR\u0000\u0000\u0001\u0000\u0000\u0000\u0002\u0000", "\u0089PNG\r\n\u001a\n\u0000", "", "abc").map { it.toByteArray(Charsets.ISO_8859_1) }
        for (img in heads + listOf(lightBelow, ops.encode(3000, 1500) { x, y -> (x + y) % 256 })) for (own in listOf(null, broken, noSize, ops)) for (shared in listOf(null, broken, ops)) for (id in listOf(null, 4)) {
            if (img.size < 100 && (own == ops || own == noSize || (own == null && shared == ops))) continue
            OldModelImage.installed = shared; ModelImage.installed = shared
            assertEquals("${img.size}", OldModelImage.part(img, own, id), ModelImage.part(img, own, id))
        }
        repeat(20_000) { val w = r.nextInt(0, 5000); val h = r.nextInt(0, 5000); assertEquals("$w $h", OldModelImage.scaled(w, h), ModelImage.scaled(w, h)) }
        assertEquals(OldModelImage.scaled(9000, 1), ModelImage.scaled(9000, 1))
    }

    @Test fun aPictureNobodyCanReadIsNotAskedAbout() = runBlocking {
        val broken = object : ImageOps by ops { override fun toJpeg(img: ByteArray, maxSide: Int, quality: Int): ByteArray { require(img.size > 4); return ops.toJpeg(img, maxSide, quality) } }
        val bad = byteArrayOf(1, 2)
        suspend fun told(images: List<ByteArray>, ask: suspend (FakeModel) -> String): String {
            val m = FakeModel(ModelReply(listOf(Part.Text("A red button")), StopReason.EndTurn, null))
            return runCatching { ask(m) }.fold({ it }, { "$it" }) + m.requests
        }
        for (images in listOf(emptyList(), listOf(bad), listOf(bad, bad), listOf(bad, lightBelow))) {
            val before = told(images) { OldVision(it, broken).ask("S", "What is it", images) }
            assertEquals(before, told(images) { VisionService(it, broken).ask("S", "What is it", images) })
            assertEquals(images.isNotEmpty() && lightBelow !in images, "BadResponse" in before)
        }
    }

    @Test fun anotherModelTakingOverIsToldToTheTask() = runBlocking {
        val told = mutableListOf<String>()
        val shared = OldVision(FakeModel(ModelError.Auth()), ops, listOf(FakeModel(ModelReply(listOf(Part.Text("Yes")), StopReason.EndTurn, null)))) { from, to, why ->
            told += "${from.name} ${to.name} ${why::class.simpleName}"
        }
        assertEquals("Yes", VisionService.of(shared).ask("S", "Is it on", listOf(lightBelow)))
        assertEquals(1, told.size)
        assertTrue(told.single().endsWith("Auth"))
    }
}
