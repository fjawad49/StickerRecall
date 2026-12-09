package io.github.fjawad49.stickerrecall

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// A sticker the user added on the phone (same fields as the web app's Sticker type).
data class CustomSticker(
    val id: String,
    val labels: List<String>,
    val meaning: String,
    val expansions: List<String>,
    // everyday messages that reuse the label's words in another sense ("i cooked dinner"); if a message is
    // closer to one of these than to the sticker's phrases, the sticker is hidden
    val negatives: List<String> = emptyList(),
) {
    val caption get() = labels.first()

    // the phrases we compare against, same as phrasesFor() in src/matching/semantic.ts
    fun phrases(): List<String> =
        (labels + listOfNotNull(meaning.ifBlank { null }) + expansions).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

// what Claude returns for a sticker
data class Variants(val expansions: List<String>, val negatives: List<String>)

// Saves user-added stickers on the phone: the list in custom_stickers.json, images in files/custom/.
// Also asks the laptop's dev server for Claude variants (POST /api/expand), so the API key stays on
// the laptop and is never put in the app.
object CustomStickers {
    const val DEFAULT_SERVER = "http://10.0.2.2:5173" // the laptop, as seen from the Android emulator

    private fun listFile(context: Context) = File(context.filesDir, "custom_stickers.json")
    fun imageFile(context: Context, id: String) = File(File(context.filesDir, "custom").apply { mkdirs() }, "$id.png")

    @Synchronized
    fun load(context: Context): List<CustomSticker> {
        val f = listFile(context)
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            CustomSticker(o.getString("id"), o.getJSONArray("labels").strings(), o.optString("meaning"), o.getJSONArray("expansions").strings(),
                o.optJSONArray("negatives")?.strings() ?: emptyList())
        }
    }

    @Synchronized
    fun save(context: Context, list: List<CustomSticker>) {
        val arr = JSONArray()
        for (s in list) arr.put(JSONObject().apply {
            put("id", s.id)
            put("labels", JSONArray(s.labels))
            put("meaning", s.meaning)
            put("expansions", JSONArray(s.expansions))
            put("negatives", JSONArray(s.negatives))
        })
        listFile(context).writeText(arr.toString())
    }

    // copy the picked image into the app, scaled down to at most 512 px
    fun saveImage(context: Context, id: String, uri: Uri) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("couldn't read the image")
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("not an image")
        val scale = minOf(1f, 512f / maxOf(bmp.width, bmp.height))
        val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        imageFile(context, id).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    fun serverUrl(context: Context): String =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("server_url", DEFAULT_SERVER)!!.trimEnd('/')

    // asks Claude (through the laptop's dev server) for ~15 variants + up to 8 negative variants.
    // Runs on a background thread.
    fun requestExpansions(context: Context, labels: List<String>, meaning: String): Variants {
        val conn = URL("${serverUrl(context)}/api/expand").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 5_000
            conn.readTimeout = 90_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("labels", JSONArray(labels)).put("meaning", meaning).toString()
            conn.outputStream.use { it.write(body.toByteArray()) }
            val ok = conn.responseCode in 200..299
            val text = (if (ok) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (!ok) error(runCatching { JSONObject(text).getString("error") }.getOrDefault("server error ${conn.responseCode}"))
            val o = JSONObject(text)
            return Variants(o.getJSONArray("expansions").strings(), o.optJSONArray("negatives")?.strings() ?: emptyList())
        } finally {
            conn.disconnect()
        }
    }

    private fun JSONArray.strings() = List(length()) { getString(it) }
}
