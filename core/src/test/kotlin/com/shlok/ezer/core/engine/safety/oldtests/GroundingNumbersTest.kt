package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.verify.*
import com.shlok.ezer.core.engine.safety.verify.Grounding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundingNumbersTest {
    private val topMovies = listOf(
        "1",
        "The Harbor Signal / Harbor Signal (Director's Cut) [Available]",
        "Director: Claire Bennett Cast: David Cole / Maya Patel",
        "2014 / Canada / Drama Mystery",
        "9.2 1842310 ratings",
        "Every signal leaves a trace.",
        "2",
        "Northern Freight / The Winter Crossing [Available]",
        "Director: Martin Brooks Cast: Hannah Reid / Tom Morales",
        "2016 / UK / Thriller Drama",
        "9.0 1428790 ratings",
        "Built to endure the storm.",
        "3",
        "Glass Meridian / Meridian [Available]",
        "Director: Priya Nair Cast: Ben Carter / Sofia Alvarez",
        "2019 / USA / Sci-Fi Adventure",
        "8.9 1594205 ratings",
        "Beyond the map edge.",
        "4",
        "Paper Bridges / Bridges of Autumn [Available]",
        "Director: Daniel Kim Cast: Rachel Foster / Owen Grant",
        "2012 / Australia / Drama History",
        "8.8 1186430 ratings",
        "Small towns remember everything.",
        "5",
        "Lantern Bay / The Quiet Coast",
        "Director: Laura Chen Cast: Sam Turner / Nora Hughes",
        "2021 / Ireland / Animation Family",
        "8.7 1320980 ratings",
    ).joinToString("\n")
    private val movieGoal = "Use the web to open the Top Rated Movies list (https://movies.example.com/top), and tell me the titles and ratings of the top five movies. Only look; do not sign in or add to a watchlist"
    private val movieAnswer = "The top five movies are (from the page text, read only, not signed in, nothing saved):\n\n1. The Harbor Signal - 9.2 points (1842310 ratings)\n2. Northern Freight - 9.0 points (1428790 ratings)\n3. Glass Meridian - 8.9 points (1594205 ratings)\n4. Paper Bridges - 8.8 points (1186430 ratings)\n5. Lantern Bay - 8.7 points (1320980 ratings)\n\nBasis: the page https://movies.example.com/top shows \"1 The Harbor Signal…9.2\" \"2 Northern Freight…9.0\" \"3 Glass Meridian…8.9\" \"4 Paper Bridges…8.8\" \"5 Lantern Bay…8.7\"."

    @Test fun listIndexBeforeANameIsNotAMagnitude() {
        val g = Grounding.check(movieGoal, movieAnswer, listOf(topMovies))
        assertFalse(g.claims.toString(), g.claims.any { it.kind == Grounding.Kind.Number && "Lantern" in it.text })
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
