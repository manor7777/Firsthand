package app.firsthand.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import app.firsthand.data.Block
import app.firsthand.data.PictureFile
import org.junit.Assert.*
import org.junit.Test

class GesturesTest {
    @Test fun pullStiffensButAlwaysMoves() {
        assertEquals(0f, pullResistance(-10f), 0f)
        assertTrue(pullResistance(50f) < 50f)
        assertTrue(pullResistance(104f) > 72f) // a comfortable pull reaches the point where it refreshes
        assertTrue(pullResistance(2000f) <= 190f)
    }

    @Test fun pullSaysWhatHappened() {
        assertEquals("2 NEW", pullResult(setOf("a"), listOf("a", "b", "c", "c"), failed = false))
        assertEquals("UP TO DATE", pullResult(setOf("a", "b"), listOf("a"), failed = false))
        assertEquals("COULD NOT REFRESH", pullResult(setOf("a"), listOf("a"), failed = true))
        assertEquals("UPDATED", pullResult(emptySet(), listOf("a"), failed = false))
    }

    @Test fun pictureCannotBeDraggedOffScreen() {
        val box = Size(400f, 800f)
        val fitted = Size(400f, 200f)
        assertEquals(Offset.Zero, clampPan(Offset(90f, 90f), 1f, box, fitted))
        assertEquals(Offset(200f, 0f), clampPan(Offset(999f, 50f), 2f, box, fitted)) // still shorter than the screen: no vertical drag
        assertEquals(Offset(-1000f, -200f), clampPan(Offset(-9999f, -9999f), 6f, box, fitted))
    }

    @Test fun zoomKeepsThePointUnderTheFingers() {
        val at = Offset(100f, -40f)
        val pan = zoomPan(Offset.Zero, at, 1f, 2.5f)
        // The spot that was under the finger (at / 1x) is drawn at spot * 2.5 + pan.
        assertEquals(at.x, at.x * 2.5f + pan.x, 0.01f)
        assertEquals(at.y, at.y * 2.5f + pan.y, 0.01f)
    }

    @Test fun pictureFormatComesFromItsBytes() {
        fun b(vararg x: Int) = ByteArray(16) { i -> x.getOrElse(i) { 0 }.toByte() }
        assertEquals("image/jpeg", PictureFile.kind(b(0xFF, 0xD8, 0xFF, 0xE0))?.mime)
        assertEquals("png", PictureFile.kind(b(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A))?.ext)
        assertEquals("image/webp", PictureFile.kind("RIFF....WEBPVP8 ".toByteArray())?.mime)
        assertEquals("image/avif", PictureFile.kind(b(0, 0, 0, 0x20) .also { "ftypavif".toByteArray().copyInto(it, 4) })?.mime)
        assertNull(PictureFile.kind("<!DOCTYPE html><html>".toByteArray()))
        assertNull(PictureFile.kind(ByteArray(0)))
    }

    @Test fun pictureNamesAreSafe() {
        assertEquals("Storm hits a b 'bad' news.jpg", PictureFile.name("Storm hits: a/b \"'bad'\" news?", "jpg"))
        assertEquals("Firsthand picture.png", PictureFile.name("///", "png"))
        assertTrue(PictureFile.name("x".repeat(300), "jpg").length <= 64)
    }

    @Test fun largerPictureOnlyWhereTheAddressAllows() {
        assertEquals("https://ichef.bbci.co.uk/ace/standard/1536/cpsprodpb/a.jpg", PictureFile.larger("https://ichef.bbci.co.uk/ace/standard/800/cpsprodpb/a.jpg"))
        assertNull(PictureFile.larger("https://ichef.bbci.co.uk/ace/standard/1536/cpsprodpb/a.jpg"))
        assertNull(PictureFile.larger("https://example.com/standard/800/a.jpg"))
    }

    @Test fun viewerListsEachPictureOnce() {
        val a = Block.Image("https://x.com/a.jpg", "A")
        val b = Block.Image("https://x.com/b.jpg", null)
        val story = app.firsthand.data.Story(id = "1", title = "t", summary = "", url = "https://x.com/1", imageUrl = "https://x.com/hero.jpg", publishedMillis = 0, category = "")
        assertEquals(listOf("https://x.com/hero.jpg", a.url, b.url), storyImages(story, listOf(Block.Paragraph("p"), a, b, a), null).map { it.url })
        assertEquals("A", storyImages(story.copy(imageUrl = a.url), listOf(Block.Paragraph("p"), a, b), null).first().caption)
    }
}
