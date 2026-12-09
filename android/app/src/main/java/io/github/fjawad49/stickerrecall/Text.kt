package io.github.fjawad49.stickerrecall

// Same text helpers as src/matching/text.ts and src/matching/lexicon.ts in the web app.

object TextUtil {
    private val apostrophes = Regex("[‘’ʼ`]")
    private val stretched = Regex("([a-z])\\1{2,}")
    private val nonWord = Regex("[^a-z0-9' ]+")
    private val spaces = Regex("\\s+")
    private val clauseSplit = Regex("[.!?,;\n]+")

    // lowercase, fix apostrophes, "gooo" -> "go", remove punctuation and extra spaces
    fun normalize(text: String): String = text.lowercase()
        .replace(apostrophes, "'")
        .replace(stretched, "$1")
        .replace(nonWord, " ")
        .replace(spaces, " ")
        .trim()

    // match on the whole message and also its last part
    fun queryParts(text: String): List<String> {
        val whole = text.trim()
        if (whole.isEmpty()) return emptyList()
        val clauses = whole.split(clauseSplit).map { it.trim() }.filter { it.isNotEmpty() }
        val last = clauses.lastOrNull()
        return if (last != null && last != whole) listOf(whole, last) else listOf(whole)
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }
}

// The hand-written slang dictionary (exported from the web app into lexicon.json).
class Lexicon(entries: Map<String, String>) {
    // multi-word terms first, like the web version
    private val terms = entries.map { (term, meaning) -> TextUtil.normalize(term) to meaning }
        .sortedByDescending { it.first.split(" ").size }

    fun meanings(text: String): List<String> {
        var t = " ${TextUtil.normalize(text)} "
        val found = ArrayList<String>()
        for ((term, meaning) in terms) {
            val needle = " $term "
            if (t.contains(needle)) {
                found.add(meaning)
                t = t.split(needle).joinToString(" ") // consume, so "no cap" doesn't also trigger "cap"
            }
        }
        return found
    }

    // "you're cooked" -> "you're cooked (doomed, in big trouble)"
    fun augment(text: String): String {
        val m = meanings(text)
        return if (m.isEmpty()) text else "$text (${m.joinToString("; ")})"
    }
}
