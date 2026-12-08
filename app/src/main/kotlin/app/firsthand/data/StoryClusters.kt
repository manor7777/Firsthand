package app.firsthand.data

/**
 * "Also covered by": the same news story from several publishers. Two stories count as the same when their headlines share most
 * of their meaningful words (Jaccard similarity on words of 3+ letters, common words left out) and they come from different
 * publishers. Pure Kotlin so it is unit-tested.
 */
object StoryClusters {
    /** Share of meaningful headline words two stories must have in common. */
    private const val MIN_SIMILARITY = 0.5
    /** And at least this many words in common, so two short headlines can't match on one word. */
    private const val MIN_SHARED = 3

    private val stop = setOf(
        "the", "and", "for", "with", "from", "that", "this", "after", "over", "into", "about", "what", "when", "will", "has", "have",
        "was", "were", "are", "its", "his", "her", "their", "they", "you", "your", "our", "not", "but", "out", "new", "says", "say",
        "said", "how", "why", "who", "can", "could", "would", "should", "more", "than", "just", "now", "live", "latest", "news", "watch",
        "video", "breaking", "update", "updates", "amid", "as", "at", "by", "in", "of", "on", "to", "up", "is", "be", "an", "a",
    )

    /** The meaningful words of a headline, lower case. */
    fun words(title: String): Set<String> =
        title.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 && it !in stop }.toSet()

    fun similar(a: Set<String>, b: Set<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val shared = a.count { it in b }
        if (shared < MIN_SHARED) return false
        return shared.toDouble() / (a.size + b.size - shared) >= MIN_SIMILARITY
    }

    /**
     * For each story, the other publishers' versions of it (newest first), keyed by address. Stories with no match are left out.
     * Each publisher counts once per story (its newest version).
     */
    fun alsoCovered(pool: List<Story>): Map<String, List<Story>> {
        val stories = pool.distinctBy { it.url }
        val w = stories.map { words(it.title) }
        // Only compare stories that share a word: an index from word to the stories using it.
        val index = HashMap<String, MutableList<Int>>()
        w.forEachIndexed { i, set -> set.forEach { index.getOrPut(it) { ArrayList() }.add(i) } }
        val out = HashMap<String, List<Story>>()
        for (i in stories.indices) {
            val candidates = HashSet<Int>()
            w[i].forEach { word -> index[word]?.let { candidates.addAll(it) } }
            val me = stories[i]
            val matches = candidates.asSequence()
                .filter { it != i && stories[it].sourceName != me.sourceName && similar(w[i], w[it]) }
                .map { stories[it] }
                .sortedByDescending { it.publishedMillis }
                .distinctBy { it.sourceName }
                .toList()
            if (matches.isNotEmpty()) out[me.url] = matches
        }
        return out
    }

    /** Drops later stories that are another publisher's version of one already in the list, keeping the list's order. */
    fun dedupe(list: List<Story>, also: Map<String, List<Story>>): List<Story> {
        if (also.isEmpty()) return list
        val covered = HashSet<String>()
        return list.filter { s ->
            if (s.url in covered) false else { also[s.url]?.forEach { covered += it.url }; true }
        }
    }
}

/** For you's mix: a round-robin across the followed items' lists, in the user's order, so every follow gets a look in. */
object ForYouMix {
    fun mix(lists: List<List<Story>>, perList: Int = 6): List<Story> =
        buildList { for (i in 0 until perList) lists.forEach { l -> l.getOrNull(i)?.let(::add) } }.distinctBy { it.url }
}

/** Rough reading time: about 230 words a minute, at least one minute. */
object ReadingTime {
    private const val WPM = 230

    fun wordCount(text: String): Int = text.split(Regex("\\s+")).count { it.any(Char::isLetterOrDigit) }

    fun minutes(words: Int): Int = ((words + WPM - 1) / WPM).coerceAtLeast(1)

    fun ofBlocks(blocks: List<Block>): Int? {
        val words = blocks.sumOf { b ->
            when (b) {
                is Block.Paragraph -> wordCount(b.text)
                is Block.Heading -> wordCount(b.text)
                is Block.Quote -> wordCount(b.text)
                is Block.Link -> wordCount(b.text)
                else -> 0
            }
        }
        return if (words < 60) null else minutes(words)
    }

    /** From a feed's embedded article HTML (tags stripped); null when there is too little text to say. */
    fun ofHtml(html: String): Int? {
        val words = wordCount(html.replace(Regex("<[^>]*>"), " "))
        return if (words < 60) null else minutes(words)
    }

    fun label(minutes: Int) = "$minutes min read"
}
