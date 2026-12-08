package app.firsthand.data

import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class EverywhereHomeTest {
    @Test fun `shared categories read Google News sections`() {
        assertEquals(EverywhereHome.Query("Tech", topic = "TECHNOLOGY"), EverywhereHome.queryFor("Tech"))
        assertEquals(EverywhereHome.Query("World", topic = "WORLD"), EverywhereHome.queryFor("World"))
        // A source's section with a shared name is the same category.
        assertEquals("TECHNOLOGY", EverywhereHome.queryFor(Categories.feedFollow("https://example.com/tech.xml", "Sky News · Technology"))?.topic)
    }

    @Test fun `specific follows are searched`() {
        assertEquals(EverywhereHome.Query("“bitcoin”", term = "bitcoin"), EverywhereHome.queryFor("kw:bitcoin"))
        assertEquals("Africa", EverywhereHome.queryFor("Africa")?.term)
        assertEquals("Derby County", EverywhereHome.queryFor(Categories.feedFollow("https://example.com/dcfc.xml", "Derby Telegraph · Derby County"))?.term)
        assertEquals("football", EverywhereHome.queryFor("Football")?.term)
    }

    @Test fun `writers and front pages have no query`() {
        assertNull(EverywhereHome.queryFor(Categories.authorFollow("Simon King")))
        assertNull(EverywhereHome.queryFor(Categories.feedFollow("https://example.com/rss.xml", "Example Post · News")))
    }

    @Test fun `queries keep order, drop repeats and are capped`() {
        val q = EverywhereHome.queries(listOf("Tech", Categories.feedFollow("https://example.com/t.xml", "Sky News · Technology"), "World"))
        assertEquals(listOf("Tech", "World"), q.map { it.label })
        assertEquals(EverywhereHome.MAX_QUERIES, EverywhereHome.queries((1..30).map { "kw:word$it" }).size)
    }

    @Test fun `section feed address uses the phone's language and country`() {
        assertEquals(
            "https://news.google.com/rss/headlines/section/topic/TECHNOLOGY?hl=en-GB&gl=GB&ceid=GB:en",
            EverywhereHome.googleSectionUrl("TECHNOLOGY", Locale.UK),
        )
    }
}
