package app.firsthand.data

import org.junit.Assert.*
import org.junit.Test

class WritersTest {
    private fun st(url: String, at: Long, authors: List<Author> = emptyList(), source: String? = null) =
        Story(url, url, "", "https://e.com/$url", null, "News", at, source = source, authors = authors)

    @Test fun bbcStoriesMatchOnTheBylinesReadFromTheirPages() {
        val pool = listOf(st("a", 1), st("b", 3), st("c", 2), st("b", 3))
        val by = mapOf(
            "https://e.com/a" to listOf(Author("Faisal Islam", "Economics editor")),
            "https://e.com/b" to listOf(Author("Ann Smith", null), Author("faisal  islam ", null)),
            "https://e.com/c" to listOf(Author("Someone Else", null)),
        )
        assertEquals(listOf("b", "a"), Writers.storiesBy("Faisal Islam", pool, by).map { it.id })
        assertTrue(Writers.storiesBy("Nobody", pool, by).isEmpty())
        assertTrue(Writers.storiesBy("  ", pool, by).isEmpty())
    }

    @Test fun feedWritersCountForOtherPublishers() {
        val s = st("x", 5, listOf(Author("Sam Coates", null)), source = "Sky News")
        assertEquals(listOf("x"), Writers.storiesBy("sam coates", listOf(s), emptyMap()).map { it.id })
    }

    @Test fun mergeKeepsOneOfEachNewestFirst() {
        assertEquals(listOf("b", "c", "a"), Writers.merge(listOf(st("a", 1), st("b", 9)), listOf(st("c", 4), st("b", 9))).map { it.id })
    }
}
