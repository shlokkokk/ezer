package com.shlok.ezer.core.engine.screen.visual

import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import com.shlok.ezer.core.screen.visual.Recall as OldRecall
import com.shlok.ezer.core.screen.visual.Shots as OldShots

class ShotsOldNewTest {
    @Test fun aPictureNumberIsNoSnapshot() {
        val (was, now) = OldShots() to Shots()
        repeat(12) {
            for (v in listOf("1", "\"1\"", "\" 2 \"", "\"01\"", "1.0", "0", "-1", "4", "11", "12", "null", "true", "\"p1\"", "[1]", "{}", "\"+1\"", "1e0", "\"\"", "99999999999")) {
                val args = Json.parseToJsonElement("""{"snapshotId":$v}""").jsonObject
                assertEquals("$it $v", was.idAsSnapshot(args)?.content.toString(), now.idAsSnapshot(args)?.content.toString())
            }
            assertEquals(was.next(), now.next())
        }
        assertEquals(null, now.idAsSnapshot(Json.parseToJsonElement("{}").jsonObject))
        assertNotNull(now.idAsSnapshot(Json.parseToJsonElement("""{"snapshotId":"3"}""").jsonObject))
    }

    @Test fun onlyTheLastScreensAreKept() {
        val r = Random(5)
        val (was, now) = OldShots() to Shots()
        repeat(60) { i ->
            val png = if (r.nextBoolean()) ByteArray(i) else null
            val app = if (r.nextBoolean()) "a$i" else null
            was.step = i; now.step = i
            was.remember(OldRecall(was.next(), was.step, app, png, "t$i"))
            now.remember(Recall(now.next(), now.step, app, png, "t$i"))
            assertEquals(was.recalls.map { listOf(it.id, it.step, it.app, it.png, it.elementsText) }, now.recalls.map { listOf(it.id, it.step, it.app, it.png, it.elementsText) })
            assertEquals(was.lastId, now.lastId)
        }
    }
}
