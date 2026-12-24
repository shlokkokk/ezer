package com.shlok.ezer.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ElsewhereTest {
    private fun e(kind: ElsewhereKind, title: String, more: String = "") = Elsewhere(kind, title, title, more) {}
    private val all = listOf(
        e(ElsewhereKind.Memory, "Likes the backup light on"), e(ElsewhereKind.Setting, "Backup and restore", "App"), e(ElsewhereKind.File, "mybackup.zip"),
        e(ElsewhereKind.Schedule, "Water the plants", "When the backup is done"), e(ElsewhereKind.Skill, "Café bill"),
    )

    private fun find(vararg terms: String) = findElsewhere(all, terms.toList()).map { it.title }

    @Test fun theBestComesFirst() =
        assertEquals(listOf("Backup and restore", "Likes the backup light on", "mybackup.zip", "Water the plants"), find("backup"))

    @Test fun everyWordHasToBeSomewhere() {
        assertEquals(listOf("Water the plants"), find("backup", "WATER"))
        assertTrue(find("backup", "nowhere").isEmpty())
    }

    @Test fun accentsDoNotMatter() = assertEquals(listOf("Café bill"), find("cafe"))

    @Test fun nothingTypedFindsNothing() = assertTrue(find().isEmpty() && find("").isEmpty())
}
