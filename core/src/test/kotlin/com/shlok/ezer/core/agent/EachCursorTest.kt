package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.batch.EachCursor
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class EachCursorTest {

    private val cursor = EachCursor()

    private fun el(ref: String, role: String, name: String): JsonObject = buildJsonObject {
        put("ref", JsonPrimitive(ref))
        put("role", JsonPrimitive(role))
        put("name", JsonPrimitive(name))
    }

    
    @Test
    fun refsChangeAcrossSnapshotsButContentKeysStayStable() {
        val first = cursor.match(
            listOf(el("@e1", "ViewGroup", "Java engineer"), el("@e2", "ViewGroup", "Product manager"), el("@e3", "ViewGroup", "Operations")),
            role = "ViewGroup", text = null,
        )
        val second = cursor.match(
            listOf(el("@e9", "ViewGroup", "Java engineer"), el("@e4", "ViewGroup", "Product manager"), el("@e7", "ViewGroup", "Operations")),
            role = "ViewGroup", text = null,
        )
        assertEquals(listOf("@e1", "@e2", "@e3"), first.map { it.ref })
        assertEquals(listOf("@e9", "@e4", "@e7"), second.map { it.ref })
        assertEquals(first.map { it.contentKey }, second.map { it.contentKey })
        assertEquals(listOf("ViewGroup|Java engineer", "ViewGroup|Product manager", "ViewGroup|Operations"), first.map { it.contentKey })
    }

    
    @Test
    fun identicalNamesGetOrdinalWithinSnapshot() {
        val items = cursor.match(
            listOf(el("@e1", "ViewGroup", "Operations"), el("@e2", "ViewGroup", "Operations"), el("@e3", "ViewGroup", "Product manager")),
            role = "ViewGroup", text = null,
        )
        assertEquals(listOf("ViewGroup|Operations", "ViewGroup|Operations", "ViewGroup|Product manager"), items.map { it.contentKey })
        assertEquals(listOf(0, 1, 0), items.map { it.ordinal })
    }

    
    @Test
    fun matchFiltersByText() {
        val items = cursor.match(
            listOf(el("@e1", "Button", "Say hi"), el("@e2", "ViewGroup", "Java engineer · Say hi"), el("@e3", "Button", "Say hi")),
            role = "Button", text = "Say hi",
        )
        assertEquals(listOf("@e1", "@e3"), items.map { it.ref })
        assertEquals(listOf(0, 1), items.map { it.ordinal })
    }

    
    @Test
    fun actionRefPreferredOverOwnRef() {
        val items = cursor.match(
            listOf(buildJsonObject {
                put("ref", JsonPrimitive("@t1"))
                put("actionRef", JsonPrimitive("@e1"))
                put("role", JsonPrimitive("TextView"))
                put("name", JsonPrimitive("Say hi"))
            }),
            role = null, text = null,
        )
        assertEquals(listOf("@e1"), items.map { it.ref })
    }
}
