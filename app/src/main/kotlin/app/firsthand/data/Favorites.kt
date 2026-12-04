package app.firsthand.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Saved stories (the heart). Kept newest-saved first and stored whole, so a favourite still opens after it has dropped out of
 * its feed. A story's embedded article HTML is only kept when small, so the stored list stays light. Pure Kotlin so it is unit-tested.
 */
object Favorites {
    const val MAX = 300
    private const val MAX_HTML = 40_000
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Story.serializer())

    /** Adds the story at the front, or removes it if it is already saved. Matched by address. */
    fun toggle(list: List<Story>, s: Story): List<Story> =
        if (list.any { it.url == s.url }) list.filterNot { it.url == s.url } else clean(listOf(s) + list)

    /** Shrinks each story for storage, drops duplicates (first wins) and caps the list. */
    fun clean(list: List<Story>): List<Story> = list
        .filter { it.url.startsWith("http") }
        .distinctBy { it.url }
        .take(MAX)
        .map { if ((it.contentHtml?.length ?: 0) > MAX_HTML) it.copy(contentHtml = null) else it }

    fun encode(list: List<Story>): String = json.encodeToString(serializer, clean(list))

    /** A damaged or missing value reads as no favourites rather than crashing. */
    fun decode(stored: String?): List<Story> =
        if (stored.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(serializer, stored) }.getOrDefault(emptyList())
}
