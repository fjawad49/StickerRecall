package io.github.fjawad49.stickerrecall

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

// Feedback learning, same rules as src/matching/feedback.ts:
// - tap a suggestion -> +0.03 for that sticker, and what you typed is saved as a new phrase for it
// - dismiss          -> -0.02 for the shown stickers
// capped at +-0.12 so it only nudges the ranking
class Feedback(context: Context) {
    companion object {
        const val INSERT_BOOST = 0.03f
        const val DISMISS_PENALTY = 0.02f
        const val MAX_BIAS = 0.12f
        const val MAX_LEARNED_PER_STICKER = 10
    }

    private val prefs = context.getSharedPreferences("feedback", Context.MODE_PRIVATE)
    private val bias = HashMap<String, Float>()
    private val learned = HashMap<String, MutableList<String>>()

    init {
        prefs.getString("bias", null)?.let { s ->
            val o = JSONObject(s)
            o.keys().forEach { bias[it] = o.getDouble(it).toFloat() }
        }
        prefs.getString("learned", null)?.let { s ->
            val o = JSONObject(s)
            o.keys().forEach { k ->
                val arr = o.getJSONArray(k)
                learned[k] = MutableList(arr.length()) { arr.getString(it) }
            }
        }
    }

    @Synchronized fun bias(id: String) = bias[id] ?: 0f
    @Synchronized fun learnedPhrases(id: String): List<String> = learned[id]?.toList() ?: emptyList()
    @Synchronized fun learnedCount() = learned.values.sumOf { it.size }

    // returns the new phrase so the matcher can add it
    @Synchronized
    fun recordInsert(id: String, typed: String): String? {
        bias[id] = (bias(id) + INSERT_BOOST).coerceIn(-MAX_BIAS, MAX_BIAS)
        val phrase = typed.trim()
        var result: String? = null
        if (phrase.isNotEmpty()) {
            val list = learned.getOrPut(id) { mutableListOf() }
            list.removeAll { it.equals(phrase, ignoreCase = true) }
            list.add(phrase)
            while (list.size > MAX_LEARNED_PER_STICKER) list.removeAt(0)
            result = phrase
        }
        save()
        return result
    }

    @Synchronized
    fun recordDismiss(ids: List<String>) {
        for (id in ids) bias[id] = (bias(id) - DISMISS_PENALTY).coerceIn(-MAX_BIAS, MAX_BIAS)
        save()
    }

    // copy of the current state, so a tap or dismiss can be undone
    class Snapshot(val bias: Map<String, Float>, val learned: Map<String, List<String>>)

    @Synchronized
    fun snapshot() = Snapshot(HashMap(bias), learned.mapValues { it.value.toList() })

    @Synchronized
    fun restore(s: Snapshot) {
        bias.clear(); bias.putAll(s.bias)
        learned.clear(); s.learned.forEach { (k, v) -> learned[k] = v.toMutableList() }
        save()
    }

    @Synchronized
    fun reset() {
        bias.clear()
        learned.clear()
        save()
    }

    private fun save() {
        val b = JSONObject().apply { bias.forEach { (k, v) -> put(k, v.toDouble()) } }
        val l = JSONObject().apply { learned.forEach { (k, v) -> put(k, JSONArray(v)) } }
        prefs.edit().putString("bias", b.toString()).putString("learned", l.toString()).apply()
    }
}
