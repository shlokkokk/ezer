package com.shlok.ezer.capsule

import org.junit.Assert.assertEquals
import org.junit.Test

class CapsuleWindowVisibilityTest {
    @Test fun finishingCloseHidesTheCardRegardlessOfAnimationProgress() {
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = false),
            capsuleWindowVisibility(expanded = false, cardOut = false, closing = false, arcOpen = false),
        )
    }

    @Test fun capsuleStaysVisibleUntilTheCardStartsOpening() {
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = false, closing = false, arcOpen = false),
        )
        assertEquals(
            CapsuleWindowVisibility(capsule = false, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = true, closing = false, arcOpen = false),
        )
    }

    @Test fun capsuleReturnsWhileTheCardIsClosing() {
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = true, closing = true, arcOpen = false),
        )
    }

    @Test fun capsuleHidesWhileArcIsOpen() {
        assertEquals(false, capsuleWindowVisibility(false, false, false, arcOpen = true).capsule)
        assertEquals(true, capsuleWindowVisibility(false, false, false, arcOpen = false).capsule)
    }

    @Test fun capsuleReturnsAsSoonAsTheArcStartsClosing() {
        assertEquals(true, capsuleWindowVisibility(false, false, false, arcOpen = true, arcClosing = true).capsule)
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = false, closing = false, arcOpen = true, arcClosing = true),
        )
    }

    @Test fun capsuleStaysHiddenFromAnEntryTapUntilTheCardIsOut() {
        assertEquals(
            CapsuleWindowVisibility(capsule = false, card = false),
            capsuleWindowVisibility(expanded = false, cardOut = false, closing = false, arcOpen = false, launching = true),
        )
        assertEquals(
            CapsuleWindowVisibility(capsule = false, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = false, closing = false, arcOpen = false, launching = true),
        )
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = true, closing = true, arcOpen = false, launching = false),
        )
    }
}
