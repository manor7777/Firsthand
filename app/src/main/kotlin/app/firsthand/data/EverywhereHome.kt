package app.firsthand.data

import java.net.URLEncoder
import java.util.Locale

/**
 * The Everywhere home page: For you built from publishers worldwide (Google News / Bing News) instead of your own sources, but
 * tailored to what you already follow. Each follow becomes one Everywhere query: a shared category (Tech, World, Sport...) reads
 * Google News' section for it, anything more specific (a keyword, a BBC topic, a local section such as "Derby County") is searched
 * across all publishers. Pure Kotlin so it is unit-tested.
 */
object EverywhereHome {
    /** One row of the Everywhere home page: a Google News section ([topic]) or a search ([term]). [label] names its chip. */
    data class Query(val label: String, val topic: String? = null, val term: String? = null) {
        /** Stable identity, also the cache key. */
        val key: String get() = topic?.let { "t:$it" } ?: "s:${term.orEmpty().lowercase()}"
    }

    /** At most this many queries, so a long follow list can't turn into a burst of requests to Google and Bing. */
    const val MAX_QUERIES = 10

    /** Google News' own sections for the shared categories that have one. */
    private val googleSections = mapOf(
        "World" to "WORLD", "UK" to "NATION", "Business" to "BUSINESS", "Tech" to "TECHNOLOGY", "Science" to "SCIENCE",
        "Health" to "HEALTH", "Culture" to "ENTERTAINMENT", "Sport" to "SPORTS",
    )

    /** Shared categories without a Google section: searched by these words instead. */
    private val searchWords = mapOf(
        "Politics" to "politics", "Environment" to "climate environment", "Education" to "education schools", "Football" to "football",
        "Crime" to "crime", "Opinion" to "opinion analysis", "Lifestyle" to "lifestyle", "Weird" to "weird news",
    )

    /** Section names that only say "the front page": nothing to search for. */
    private val generic = setOf("news", "home", "homepage", "front page", "top stories", "latest", "latest news", "all", "main", "headlines", "top news", "most read")

    /** The query for one follow, or null if it has none (writers, front pages). */
    fun queryFor(f: String): Query? {
        Categories.sharedOf(f)?.let { shared ->
            googleSections[shared]?.let { return Query(shared, topic = it) }
            searchWords[shared]?.let { return Query(shared, term = it) }
        }
        return when {
            Categories.isKeyword(f) -> f.removePrefix(Categories.KW).trim().takeIf { it.length >= 2 }?.let { Query("“$it”", term = it) }
            Categories.isEverywhere(f) -> Categories.everywhereTerm(f).takeIf { it.length >= 2 }?.let { Query("“$it”", term = it) }
            Categories.isTopic(f) -> Categories.topicName(f).let { Query(it, term = it) }
            Categories.isAnyAuthor(f) -> null
            else -> Categories.sectionOf(f)?.trim()?.takeIf { it.length >= 2 && it.lowercase() !in generic }?.let { Query(it, term = it) }
        }
    }

    /** The queries for a follow list, in the user's order, without repeats (BBC Tech and Sky Technology are one Tech). */
    fun queries(follows: List<String>): List<Query> = follows.mapNotNull(::queryFor).distinctBy { it.key }.take(MAX_QUERIES)

    /** Google News' feed for one of its sections, in the user's language and country. */
    fun googleSectionUrl(topic: String, locale: Locale = Locale.getDefault()): String {
        val lang = locale.language.ifEmpty { "en" }
        val country = locale.country.ifEmpty { "US" }
        val t = URLEncoder.encode(topic, "UTF-8")
        return "https://${Everywhere.GOOGLE_HOST}/rss/headlines/section/topic/$t?hl=$lang-$country&gl=$country&ceid=$country:$lang"
    }
}
