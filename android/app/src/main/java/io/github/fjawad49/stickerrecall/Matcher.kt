package io.github.fjawad49.stickerrecall

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class Sticker(val id: String, val emoji: String, val caption: String)
data class Suggestion(val sticker: Sticker, val score: Float, val phrase: String)

// StickerRecall's matcher, same logic as src/matching/semantic.ts:
// embed the message, compare with every sticker phrase (cosine), best phrase per sticker,
// keep stickers >= threshold, hide a sticker if the message is closer to one of its negative variants,
// add the feedback boost, return the top 3.
class Matcher(private val context: Context, private val embedder: Embedder, private val feedback: Feedback) {
    companion object {
        const val THRESHOLD = 0.47f // same as the web app
    }

    private class Phrase(var stickerIndex: Int, val text: String, val vec: FloatArray, val negative: Boolean = false)

    private val list = ArrayList<Sticker>()
    // a copy, so the keyboard can read it while stickers are being added
    val stickers: List<Sticker> @Synchronized get() = list.toList()
    val lexicon: Lexicon
    private val phrases = ArrayList<Phrase>()

    init {
        val assets = context.assets
        val sj = JSONArray(assets.open("stickers.json").bufferedReader().readText())
        for (i in 0 until sj.length()) {
            val o = sj.getJSONObject(i)
            list.add(Sticker(o.getString("id"), o.getString("emoji"), o.getString("caption")))
        }
        val lj = JSONObject(assets.open("lexicon.json").bufferedReader().readText())
        lexicon = Lexicon(lj.keys().asSequence().associateWith { lj.getString(it) })

        // sticker phrases + vectors were computed by the web code (npm run export-android)
        val pj = JSONArray(assets.open("phrases.json").bufferedReader().readText())
        val bytes = assets.open("phrases.bin").use { it.readBytes() }
        val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val dim = floats.capacity() / pj.length()
        val index = list.withIndex().associate { (i, s) -> s.id to i }
        for (i in 0 until pj.length()) {
            val o = pj.getJSONObject(i)
            val vec = FloatArray(dim)
            floats.position(i * dim)
            floats.get(vec)
            val si = index[o.getString("sticker")] ?: continue
            phrases.add(Phrase(si, o.getString("text"), vec, o.optBoolean("negative")))
        }

        // stickers the user added on the phone (My stickers screen)
        for (c in CustomStickers.load(context)) embedSticker(c)

        // phrases this user taught it earlier (feedback)
        for ((i, s) in list.withIndex()) {
            for (p in feedback.learnedPhrases(s.id)) phrases.add(Phrase(i, p, embedder.embed(lexicon.augment(p))))
        }
    }

    @Synchronized
    fun rank(text: String, k: Int = 3): List<Suggestion> {
        val parts = TextUtil.queryParts(text)
        if (parts.isEmpty()) return emptyList()
        val queries = parts.map { embedder.embed(lexicon.augment(it)) }

        val bestScore = FloatArray(list.size) { -1f }
        val bestPhrase = arrayOfNulls<String>(list.size)
        val bestNegative = FloatArray(list.size) { -1f }
        for (q in queries) for (p in phrases) {
            val s = TextUtil.cosine(q, p.vec)
            if (p.negative) {
                if (s > bestNegative[p.stickerIndex]) bestNegative[p.stickerIndex] = s
            } else if (s > bestScore[p.stickerIndex]) {
                bestScore[p.stickerIndex] = s
                bestPhrase[p.stickerIndex] = p.text
            }
        }
        return list.indices
            .filter { bestScore[it] >= THRESHOLD } // check threshold before adding the boost
            .filter { bestNegative[it] <= bestScore[it] } // the message is closer to a "not this" phrase
            .map { Suggestion(list[it], bestScore[it] + feedback.bias(list[it].id), bestPhrase[it] ?: "") }
            .sortedByDescending { it.score }
            .take(k)
    }

    // add a learned phrase without redoing everything
    @Synchronized
    fun addPhrase(stickerId: String, text: String) {
        val i = list.indexOfFirst { it.id == stickerId }
        if (i >= 0) phrases.add(Phrase(i, text, embedder.embed(lexicon.augment(text))))
    }

    // undo addPhrase (the user undid sending a sticker): removes the last copy of that phrase
    @Synchronized
    fun removePhrase(stickerId: String, text: String) {
        val i = list.indexOfFirst { it.id == stickerId }
        val j = phrases.indexOfLast { it.stickerIndex == i && !it.negative && it.text == text }
        if (j >= 0) phrases.removeAt(j)
    }

    // a sticker added on the phone: embed its labels, meaning and Claude variants (slang-augmented like the rest)
    @Synchronized
    fun addSticker(c: CustomSticker) {
        removeSticker(c.id) // replaces it if it's already there (e.g. after regenerating variants)
        embedSticker(c)
        for (p in feedback.learnedPhrases(c.id)) phrases.add(Phrase(list.size - 1, p, embedder.embed(lexicon.augment(p))))
    }

    @Synchronized
    fun removeSticker(id: String) {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        list.removeAt(i)
        phrases.removeAll { it.stickerIndex == i }
        for (p in phrases) if (p.stickerIndex > i) p.stickerIndex--
    }

    private fun embedSticker(c: CustomSticker) {
        list.add(Sticker(c.id, "🖼️", c.caption))
        val i = list.size - 1
        for (text in c.phrases()) phrases.add(Phrase(i, text, embedder.embed(lexicon.augment(text))))
        for (text in c.negatives) phrases.add(Phrase(i, text, embedder.embed(lexicon.augment(text)), negative = true))
    }
}
