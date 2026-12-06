package app.firsthand.data

import org.junit.Assert.*
import org.junit.Test

class VideoHintTest {
    private val desc = "A short description of the clip that is long enough to be shown under the player."

    @Test fun scriptBuiltPlayerIsHintedAndDescribed() {
        val html = """<html><head><meta property="og:type" content="video.other"><meta property="og:description" content="$desc"></head><body><div id="player"></div></body></html>"""
        val p = ExternalArticle.parse(html, "https://news.example.com/video/clip-123", "Example")
        assertTrue(p.videoHint)
        assertEquals(desc, p.description)
        assertTrue(p.blocks.isEmpty())
    }

    @Test fun directVideoNeedsNoHint() {
        val html = """<html><body><video src="https://cdn.example.com/clip.mp4"></video></body></html>"""
        assertFalse(ExternalArticle.parse(html, "https://news.example.com/a", "Example").videoHint)
    }

    @Test fun plainArticleIsNotHinted() {
        assertFalse(ExternalArticle.parse("<html><body><p>Short.</p></body></html>", "https://news.example.com/story/1", "Example").videoHint)
    }
}
