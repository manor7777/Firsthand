package app.firsthand.data

/**
 * Stories by one writer, from what the app has already loaded. BBC feeds don't name writers, so their stories are
 * matched on the bylines read from the article pages ([bylines], by URL); other publishers' stories carry their writers.
 */
object Writers {
    fun storiesBy(name: String, pool: List<Story>, bylines: Map<String, List<Author>>): List<Story> {
        val want = Author.key(name)
        if (want.isEmpty()) return emptyList()
        return pool.filter { s -> (s.authors.ifEmpty { bylines[s.url].orEmpty() }).any { Author.key(it.name) == want } }
            .distinctBy { it.url }.sortedByDescending { it.publishedMillis }
    }

    /** [found] (e.g. a search) plus [loaded], one entry per story, newest first. */
    fun merge(found: List<Story>, loaded: List<Story>): List<Story> =
        (found + loaded).distinctBy { it.url }.sortedByDescending { it.publishedMillis }
}
