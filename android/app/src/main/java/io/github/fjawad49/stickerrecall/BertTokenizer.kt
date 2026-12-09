package io.github.fjawad49.stickerrecall

import java.text.Normalizer

// Splits text into the token ids the model understands (BERT "WordPiece", lowercase).
// Mirrors the tokenizer.json that transformers.js uses for all-MiniLM-L6-v2, so the phone
// produces the same tokens (and so the same vectors) as the web app.
class BertTokenizer(private val vocab: Map<String, Int>, private val maxLen: Int = 128) {
    private val unk = vocab.getValue("[UNK]")
    private val cls = vocab.getValue("[CLS]")
    private val sep = vocab.getValue("[SEP]")

    fun encode(text: String): IntArray {
        val ids = ArrayList<Int>()
        ids.add(cls)
        for (word in basicTokenize(text)) {
            ids.addAll(wordPiece(word))
            if (ids.size >= maxLen - 1) break
        }
        val body = if (ids.size > maxLen - 1) ids.subList(0, maxLen - 1) else ids
        return (body + sep).toIntArray()
    }

    // clean text, space out Chinese chars, lowercase, strip accents, split on spaces and punctuation
    private fun basicTokenize(text: String): List<String> {
        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp == 0 || cp == 0xFFFD || isControl(cp) -> {}
                isWhitespace(cp) -> sb.append(' ')
                isChinese(cp) -> sb.append(' ').appendCodePoint(cp).append(' ')
                else -> sb.appendCodePoint(cp)
            }
        }
        val s = Normalizer.normalize(sb.toString().lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")

        val out = ArrayList<String>()
        for (chunk in s.split(' ')) {
            if (chunk.isEmpty()) continue
            val cur = StringBuilder()
            var j = 0
            while (j < chunk.length) {
                val cp = chunk.codePointAt(j)
                j += Character.charCount(cp)
                if (isPunctuation(cp)) {
                    if (cur.isNotEmpty()) out.add(cur.toString()).also { cur.setLength(0) }
                    out.add(String(Character.toChars(cp)))
                } else {
                    cur.appendCodePoint(cp)
                }
            }
            if (cur.isNotEmpty()) out.add(cur.toString())
        }
        return out
    }

    // greedy longest-match: "unbelievable" -> "un", "##bel", "##ievable"
    private fun wordPiece(word: String): List<Int> {
        if (word.codePointCount(0, word.length) > 100) return listOf(unk)
        val pieces = ArrayList<Int>()
        var start = 0
        while (start < word.length) {
            var end = word.length
            var found: Int? = null
            while (start < end) {
                val sub = (if (start > 0) "##" else "") + word.substring(start, end)
                val id = vocab[sub]
                if (id != null) {
                    found = id
                    break
                }
                end--
            }
            if (found == null) return listOf(unk) // the whole word becomes [UNK], like the original
            pieces.add(found)
            start = end
        }
        return pieces
    }

    private fun isWhitespace(cp: Int) =
        cp == ' '.code || cp == '\t'.code || cp == '\n'.code || cp == '\r'.code ||
            Character.getType(cp) == Character.SPACE_SEPARATOR.toInt()

    private fun isControl(cp: Int): Boolean {
        if (cp == '\t'.code || cp == '\n'.code || cp == '\r'.code) return false
        return when (Character.getType(cp)) {
            Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.PRIVATE_USE.toInt(),
            Character.SURROGATE.toInt(), Character.UNASSIGNED.toInt() -> true
            else -> false
        }
    }

    private fun isPunctuation(cp: Int): Boolean {
        if (cp in 33..47 || cp in 58..64 || cp in 91..96 || cp in 123..126) return true
        return when (Character.getType(cp)) {
            Character.CONNECTOR_PUNCTUATION.toInt(), Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(), Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(), Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt() -> true
            else -> false
        }
    }

    private fun isChinese(cp: Int) =
        cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0x20000..0x2A6DF ||
            cp in 0x2A700..0x2B73F || cp in 0x2B740..0x2B81F || cp in 0x2B820..0x2CEAF ||
            cp in 0xF900..0xFAFF || cp in 0x2F800..0x2FA1F
}
