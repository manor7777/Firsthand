package app.firsthand.data

import org.junit.Assert.*
import org.junit.Test

class BarOrderTest {
    @Test fun `a stored order is repaired`() {
        assertEquals(BarOrder.default, BarOrder.parse(null))
        assertEquals(listOf("mynews", "foryou", "favorites", "search"), BarOrder.parse("mynews,foryou"))
        assertEquals(listOf("search", "foryou", "mynews", "favorites"), BarOrder.parse("search, foryou ,search,bogus"))
    }

    @Test fun `the old breaking button is dropped from a stored order`() {
        // Before Breaking moved into For you the bar held it; an upgrade keeps the user's order and gains Favourites at the end.
        assertEquals(listOf("mynews", "foryou", "search", "favorites"), BarOrder.parse("mynews,foryou,breaking,search"))
    }

    @Test fun `home is the first page, skipping search`() {
        assertEquals("foryou", BarOrder.home(listOf("foryou", "mynews", "favorites", "search")))
        assertEquals("mynews", BarOrder.home(listOf("search", "mynews", "foryou", "favorites")))
        assertEquals("favorites", BarOrder.home(listOf("favorites", "search", "foryou", "mynews")))
        assertEquals("foryou", BarOrder.home(listOf("search")))
    }

    @Test fun `encode round trips`() {
        val o = listOf("mynews", "search", "foryou", "favorites")
        assertEquals(o, BarOrder.parse(BarOrder.encode(o)))
    }
}
