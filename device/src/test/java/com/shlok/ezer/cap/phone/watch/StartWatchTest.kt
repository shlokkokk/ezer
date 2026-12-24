package com.shlok.ezer.cap.phone.watch

import org.junit.Assert.assertEquals
import org.junit.Test

class StartWatchTest {
    @Test fun theSmallPictureKeepsTheShapeAndHasEvenSides() {
        assertEquals(72 to 160, StartWatch.smallSize(1080, 2400))
        assertEquals(160 to 72, StartWatch.smallSize(2400, 1080))
        assertEquals(72 to 78, StartWatch.smallSize(1812, 1972))
        assertEquals(72 to 256, StartWatch.smallSize(100, 4000))
    }
}
