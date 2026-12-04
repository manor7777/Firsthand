package app.firsthand.data

import org.junit.Assert.*
import org.junit.Test

class FavoritesTest {
    private fun story(n: Int, html: String? = null) = Story(
        "id$n", "Title $n", "Summary", "https://example.com/$n", null, "World", 1000L * n,
        source = "Example", authors = listOf(Author("A Writer", "Reporter")), contentHtml = html, tags = listOf("t"),
    )

    @Test fun `toggle saves newest first and a second toggle removes`() {
        val one = Favorites.toggle(emptyList(), story(1))
        val two = Favorites.toggle(one, story(2))
        assertEquals(listOf("https://example.com/2", "https://example.com/1"), two.map { it.url })
        assertEquals(listOf("https://example.com/1"), Favorites.toggle(two, story(2)).map { it.url })
    }

    @Test fun `stories round trip through storage`() {
        val list = listOf(story(2), story(1, "<p>hi</p>"))
        assertEquals(list, Favorites.decode(Favorites.encode(list)))
    }

    @Test fun `bad or missing storage reads as empty`() {
        assertTrue(Favorites.decode(null).isEmpty())
        assertTrue(Favorites.decode("").isEmpty())
        assertTrue(Favorites.decode("{not json").isEmpty())
    }

    @Test fun `huge embedded html is not stored and the list is capped`() {
        val big = story(1, "x".repeat(50_000))
        assertNull(Favorites.clean(listOf(big)).single().contentHtml)
        val many = (1..Favorites.MAX + 20).map { story(it) }
        assertEquals(Favorites.MAX, Favorites.clean(many).size)
    }
}
