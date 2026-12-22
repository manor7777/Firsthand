package app.firsthand.data

/** What a downloaded picture is and what to call it once saved. Pure Kotlin, so it can be unit-tested. */
object PictureFile {
    class Kind(val mime: String, val ext: String)

    /** The picture's real format, from its first bytes (addresses and servers' labels are often wrong). Null when it isn't a picture. */
    fun kind(b: ByteArray): Kind? {
        fun at(i: Int, s: String) = b.size >= i + s.length && s.indices.all { b[i + it] == s[it].code.toByte() }
        return when {
            b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() -> Kind("image/jpeg", "jpg")
            at(1, "PNG\r\n") -> Kind("image/png", "png")
            at(0, "GIF8") -> Kind("image/gif", "gif")
            at(0, "RIFF") && at(8, "WEBP") -> Kind("image/webp", "webp")
            at(4, "ftypavif") || at(4, "ftypavis") -> Kind("image/avif", "avif")
            at(4, "ftyphei") || at(4, "ftypmif1") -> Kind("image/heic", "heic")
            else -> null
        }
    }

    /** "Storm Bert: 'It's bad' ..." becomes "Storm Bert It's bad.jpg": safe characters, a sensible length. */
    fun name(title: String, ext: String): String {
        val base = title.replace(Regex("[^\\p{L}\\p{N}'\\- ]"), " ").replace(Regex("\\s+"), " ").trim().take(60).trim()
        return base.ifEmpty { "Firsthand picture" } + "." + ext
    }

    /** A larger version of a picture where its address says how to ask for one (BBC's image service). Null when it doesn't. */
    fun larger(url: String): String? {
        if (!url.startsWith("https://ichef.bbci.co.uk/")) return null
        val bigger = url.replace(Regex("/standard/(\\d{1,3}|10\\d\\d)/"), "/standard/1536/")
        return bigger.takeIf { it != url }
    }
}
