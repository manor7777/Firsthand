package app.firsthand.data

import org.junit.Assert.*
import org.junit.Test

class StoryClustersTest {
    private fun story(url: String, title: String, source: String?, at: Long = 0L) =
        Story(url, title, "", "https://$url", null, "World", at, source = source)

    @Test fun `the same story from two publishers is grouped`() {
        val bbc = story("bbc", "Bank of England cuts interest rates to 3.5%", null, 10)
        val sky = story("sky", "Bank of England cuts interest rates again", "Sky News", 20)
        val other = story("guardian", "Storm warning issued for northern England", "Guardian", 30)
        val also = StoryClusters.alsoCovered(listOf(bbc, sky, other))
        assertEquals(listOf("https://sky"), also["https://bbc"]?.map { it.url })
        assertEquals(listOf("https://bbc"), also["https://sky"]?.map { it.url })
        assertNull(also["https://guardian"])
    }

    @Test fun `one publisher's two stories are not grouped`() {
        val a = story("a", "Bank of England cuts interest rates", "Sky News")
        val b = story("b", "Bank of England cuts interest rates again", "Sky News")
        assertTrue(StoryClusters.alsoCovered(listOf(a, b)).isEmpty())
    }

    @Test fun `headlines sharing one or two words are different stories`() {
        val a = story("a", "England win the cricket", null)
        val b = story("b", "England lose the football", "Sky News")
        assertTrue(StoryClusters.alsoCovered(listOf(a, b)).isEmpty())
    }

    @Test fun `dedupe keeps the first version and drops the others`() {
        val bbc = story("bbc", "Bank of England cuts interest rates to 3.5%", null)
        val sky = story("sky", "Bank of England cuts interest rates again", "Sky News")
        val other = story("x", "Something else entirely happened today", "Guardian")
        val list = listOf(bbc, other, sky)
        assertEquals(listOf(bbc, other), StoryClusters.dedupe(list, StoryClusters.alsoCovered(list)))
    }

    @Test fun `mix takes turns across lists`() {
        val a = listOf(story("a1", "A one", null), story("a2", "A two", null))
        val b = listOf(story("b1", "B one", "X"))
        assertEquals(listOf("a1", "b1", "a2"), ForYouMix.mix(listOf(a, b)).map { it.id })
    }

    @Test fun `reading time rounds up and needs some text`() {
        assertNull(ReadingTime.ofBlocks(listOf(Block.Paragraph("Too short."))))
        val words = List(460) { "word" }.joinToString(" ")
        assertEquals(2, ReadingTime.ofBlocks(listOf(Block.Paragraph(words))))
        assertEquals(1, ReadingTime.ofHtml("<p>" + List(100) { "word" }.joinToString(" ") + "</p>"))
        assertEquals("3 min read", ReadingTime.label(3))
    }
}
