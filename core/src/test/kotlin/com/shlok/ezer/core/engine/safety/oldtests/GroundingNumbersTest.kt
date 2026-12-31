package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.verify.*
import com.shlok.ezer.core.engine.safety.verify.Grounding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundingNumbersTest {
    private val douban = listOf(
        "1",
        "The Shawshank Redemption / Rita Hayworth and Shawshank Redemption [Playable]",
        "Director: Frank Darabont Cast: Tim Robbins /...",
        "1994 / USA / Crime Drama",
        "9.7 3353028 ratings",
        "Hope sets you free.",
        "2",
        "Farewell My Concubine / Ba wang bie ji [Playable]",
        "Director: Kaige Chen Cast: Leslie Cheung / Fengyi Zha...",
        "1993 / China Hong Kong / Drama Romance",
        "9.6 2461563 ratings",
        "Peerless.",
        "3",
        "Titanic / Le Titanic [Playable]",
        "Director: James Cameron Cast: Leonardo...",
        "1997 / USA / Drama Romance Disaster",
        "9.5 2539108 ratings",
        "What is lost is forever.",
        "4",
        "Forrest Gump / Run Forrest [Playable]",
        "Director: Robert Zemeckis Cast: Tom Hanks / ...",
        "1994 / USA / Drama Romance",
        "9.5 2465323 ratings",
        "A modern history of America.",
        "5",
        "Spirited Away / Sen to Chihiro no Kamikakushi",
        "Director: Hayao Miyazaki Cast: Rumi Hîragi / Miy...",
        "2001 / Japan / Drama Animation Fantasy",
        "9.4 2577745 ratings",
    ).joinToString("\n")
    private val doubanGoal = "Use the web to open the IMDb Top 250 (https://www.imdb.com/chart/top), and tell me the titles and ratings of the top five movies. Only look; do not sign in or add to a watchlist"
    private val doubanAnswer = "The movie Top250 top five are (from the page text, read only, not signed in, nothing marked):\n\n1. The Shawshank Redemption - 9.7 points (3353028 ratings)\n2. Farewell My Concubine - 9.6 points (2461563 ratings)\n3. Titanic - 9.5 points (2539108 ratings)\n4. Forrest Gump - 9.5 points (2465323 ratings)\n5. Spirited Away - 9.4 points (2577745 ratings)\n\nBasis: the page https://movie.example.com/top250 shows \"1 The Shawshank Redemption…9.7\" \"2 Farewell My Concubine…9.6\" \"3 Titanic…9.5\" \"4 Forrest Gump…9.5\" \"5 Spirited Away…9.4\"."

    @Test fun listIndexBeforeANameIsNotAMagnitude() {
        val g = Grounding.check(doubanGoal, doubanAnswer, listOf(douban))
        assertFalse(g.claims.toString(), g.claims.any { it.kind == Grounding.Kind.Number && "Spirited" in it.text })
        assertEquals(g.unmatched.toString(), true, g.found)
        assertEquals(false, Grounding.check("", "46 thousand downloads", listOf("4.6 billion installs")).found)
        assertEquals(true, Grounding.check("", "4.6 billion downloads\nBasis: \"4.6 billion installs\"", listOf("4.6 billion installs")).found)
    }

    private val rivers = listOf("Mississippi main stem 6397 km long", "Missouri total length about 5464 km")

    @Test fun computationAcceptsUnitSynonyms() {
        val a = "The Mississippi is 933 km longer: 6397 km − 5464 km = 933 km\nBasis: \"main stem 6397 km long\" \"Missouri total length about 5464 km\""
        assertEquals(Grounding.check("", a, rivers).unmatched.toString(), true, Grounding.check("", a, rivers).found)
        val b = "The Mississippi is 933 km longer: 6397 (Mississippi entry) − 5464 (Missouri entry) = 933\nBasis: \"main stem 6397 km long\" \"Missouri total length about 5464 km\""
        assertEquals(true, Grounding.check("", b, rivers).found)
    }

    @Test fun markupDoesNotHideTheComputation() {
        val screens = listOf("Mississippi total length 6363 km, the first river of the country", "Missouri main stem 5464 km")
        val a = "- **Mississippi**: total length **6363 km**\n- Difference about 6363 − 5464 = **899** km\nBasis: \"total length 6363 km\" \"main stem 5464 km\""
        assertEquals(Grounding.check("", a, screens).unmatched.toString(), true, Grounding.check("", a, screens).found)
        val invented = "- Difference about **899** km\nBasis: \"total length 6363 km\" \"main stem 5464 km\""
        assertFalse(Grounding.check("", invented, screens).found == true)
    }

    @Test fun computationRejectsWrongUnits() {
        val metres = "The Mississippi is 933 km longer: 6397 km − 5464 m = 933 km\nBasis: \"main stem 6397 km long\" \"Missouri total length about 5464 km\""
        assertFalse(Grounding.check("", metres, listOf("Mississippi main stem 6397 km long", "Missouri 5464 m")).found == true)
        val mixed = "Difference $933: 6397 km − 5464 km = $933\nBasis: \"main stem 6397 km long\" \"Missouri total length about 5464 km\""
        assertFalse(Grounding.check("", mixed, rivers).found == true)
        val ok = "Difference 5 m: 6 km − 5995 m = 5 m\nBasis: \"whole trip 6 km\" \"walked 5995 m\""
        assertTrue(Grounding.check("", ok, listOf("whole trip 6 km", "walked 5995 m")).found == true)
    }
}
