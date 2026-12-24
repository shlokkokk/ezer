package com.shlok.ezer.chat.ui

import com.shlok.ezer.settings.RecommendedTask
import com.shlok.ezer.ui.theme.EzerIcons
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class EmptyIdeasTest {
    private fun idea(id: String, scene: String? = null, promo: Boolean = false) =
        Idea(RecommendedTask(id, id, id), EzerIcons.Spark, scene, if (promo) id else null)

    
    @Test fun promosComeFirst() {
        val promos = listOf(idea("star", promo = true), idea("follow", promo = true), idea("group", promo = true))
        val picked = pickIdeas(promos, listOf(idea("a", "food")), Random(1)) { error("no padding needed") }
        assertEquals(listOf("star", "follow", "group"), picked.map { it.task.id })
    }

    
    @Test fun libraryFillsWithDistinctScenes() {
        val library = listOf(idea("f1", "food"), idea("f2", "food"), idea("f3", "food"), idea("g1", "go"), idea("s1", "shop"))
        repeat(20) { seed ->
            val picked = pickIdeas(listOf(idea("star", promo = true)), library, Random(seed)) { emptyList() }
            assertEquals(3, picked.size)
            assertEquals("star", picked.first().task.id)
            val scenes = picked.drop(1).map { it.scene }
            assertEquals(scenes.distinct(), scenes)
        }
    }

    
    @Test fun fillerCoversMissingApps() {
        val picked = pickIdeas(emptyList(), emptyList(), Random(0)) { listOf(idea("maps"), idea("camera"), idea("sms"), idea("dark")) }
        assertEquals(3, picked.size)
    }

    
    @Test fun librarySetsCoverThreeScenes() {
        val root = Json.parseToJsonElement(com.shlok.ezer.core.RepoSources().findAsset("chat/empty_ideas.json").readText()).jsonObject
        listOf("intl").forEach { set ->
            val scenes = root.getValue(set).jsonArray.map { it.jsonObject.getValue("scene").jsonPrimitive.content }
            assertTrue("$set fewer than three scenes", scenes.distinct().size >= 3)
            assertTrue("$set should not exist perk", "perk" !in scenes)
            scenes.forEach { assertTrue("$set scene $it no icon", sceneIcon(it) != EzerIcons.Spark) }
        }
    }
}
