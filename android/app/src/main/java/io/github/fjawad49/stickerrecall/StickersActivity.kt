package io.github.fjawad49.stickerrecall

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// "My stickers": add your own sticker on the phone (image + your own words), like the web app's
// sticker editor. Claude variants come from the laptop's dev server, so the API key never goes
// in the app. New stickers show up in the keyboard right away.
class StickersActivity : Activity() {
    companion object {
        private const val PICK_IMAGE = 1
        const val EXTRA_LABEL = "label" // prefilled label (from the keyboard's ＋ button)
        const val EXTRA_FROM_KEYBOARD = "fromKeyboard" // opened from the keyboard: go straight to the gallery
    }

    private val pad by lazy { (16 * resources.displayMetrics.density).toInt() }
    private lateinit var preview: ImageView
    private lateinit var noImage: TextView
    private lateinit var labelsInput: EditText
    private lateinit var meaningInput: EditText
    private lateinit var status: TextView
    private lateinit var listView: LinearLayout
    private lateinit var scroller: ScrollView
    private var pickedImage: Uri? = null
    private var pickedCopy: java.io.File? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "My stickers"
        actionBar?.setDisplayHomeAsUpEnabled(true) // ← back to where you came from (chat or setup screen)
        Engine.load(this)
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        col.addView(heading("Add a sticker"))
        col.addView(text("Choose your sticker image (a cut-out PNG works best) from your gallery and describe it in your own words. Claude then writes ~15 other ways to say it (slang and paraphrases), once, so the keyboard can suggest it while you type."))

        // image preview with a "No image yet" prompt until one is chosen
        val frame = android.widget.FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#F0F1F4")) }
        noImage = TextView(this).apply {
            text = "No image yet"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#7A7F8A"))
        }
        preview = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        frame.addView(noImage, android.widget.FrameLayout.LayoutParams(-1, -1))
        frame.addView(preview, android.widget.FrameLayout.LayoutParams(-1, -1))
        col.addView(frame, LinearLayout.LayoutParams(dp(96), dp(96)).apply { topMargin = dp(8) })
        col.addView(button("Choose from gallery") { pickFromGallery() })

        // labels stay visible above the fields (hints disappear once you type)
        col.addView(fieldLabel("Your words for it (separate several with commas)"))
        labelsInput = edit("e.g. we're so back")
        intent.getStringExtra(EXTRA_LABEL)?.let { labelsInput.setText(it) }
        col.addView(labelsInput)
        col.addView(fieldLabel("What it means to you (optional)"))
        meaningInput = edit("e.g. things are going well again")
        col.addView(meaningInput)
        col.addView(button("Add sticker") { create() })
        status = text("")
        col.addView(status)

        col.addView(heading("Your stickers"))
        col.addView(text("Tap a sticker to see your words for it, its other ways to say it, and what it learned from your taps."))
        listView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(listView)

        col.addView(heading("Laptop server (for getting other ways to say it)"))
        col.addView(text("Run \"npm run dev:phone\" in the StickerRecall folder on your laptop. The API key stays on the laptop. Emulator: http://10.0.2.2:5173. Real phone on the same Wi-Fi: the Network link it prints."))
        val server = edit(CustomStickers.DEFAULT_SERVER).apply {
            setText(CustomStickers.serverUrl(this@StickersActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        col.addView(server)
        col.addView(button("Save server address") {
            prefs.edit().putString("server_url", server.text.toString().trim().ifEmpty { CustomStickers.DEFAULT_SERVER }).apply()
            status.text = "Server saved: ${CustomStickers.serverUrl(this)}"
        })

        scroller = ScrollView(this).apply { addView(col) }
        setContentView(scroller)
        renderList()
        // opened from the keyboard's ＋: go straight to the gallery
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_FROM_KEYBOARD, false)) pickFromGallery()
    }

    // the phone's image chooser: recent images, Gallery/Photos, Downloads
    private fun pickFromGallery() {
        startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), PICK_IMAGE)
    }

    private fun setPicked(uri: Uri) {
        val bmp = runCatching { contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } }.getOrNull()
        if (bmp == null) return run { status.text = "Couldn't read that image" }
        pickedImage = uri
        preview.setImageBitmap(bmp)
        noImage.visibility = View.GONE
        status.text = ""
        // the image is only readable for a short time, so copy it now
        pickedCopy = java.io.File(cacheDir, "picked.png").also { f -> f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
    }

    // the ← in the title bar: go back to the chat or setup screen
    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_IMAGE && resultCode == RESULT_OK) {
            data?.data?.let { setPicked(it) }
        }
    }

    private fun create() {
        if (busy) return
        val image = pickedCopy?.let { Uri.fromFile(it) } ?: return run { status.text = "Choose an image first" }
        val labels = labelsInput.text.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (labels.isEmpty()) return run { status.text = "Add at least one word or phrase for it" }
        val meaning = meaningInput.text.toString().trim()
        val id = "custom-${System.currentTimeMillis()}"

        busy = true
        status.text = "Adding… getting other ways to say it"
        Thread {
            val result = try {
                CustomStickers.saveImage(this, id, image)
                val (v, err) = expand(labels, meaning)
                val expansions = v.expansions
                val sticker = CustomSticker(id, labels, meaning, v.expansions, v.negatives)
                CustomStickers.save(this, CustomStickers.load(this) + sticker)
                Engine.worker.execute { Engine.matcher?.addSticker(sticker) }
                if (err == null) "Added \"${labels.first()}\" with ${expansions.size} other ways to say it. Try it in the keyboard!"
                else "Added \"${labels.first()}\", but $err. It only matches your own words for now; tap \"Get more ways to say it\" once the laptop server is running."
            } catch (e: Exception) {
                "Couldn't add the sticker: ${e.message}"
            }
            runOnUiThread {
                busy = false
                status.text = result
                if (result.startsWith("Added")) {
                    pickedImage = null
                    pickedCopy = null
                    preview.setImageDrawable(null)
                    noImage.visibility = View.VISIBLE
                    labelsInput.text.clear()
                    meaningInput.text.clear()
                }
                // stay here and open the new sticker so its other ways to say it can be checked
                // (the ← in the title bar goes back to the chat)
                if (result.startsWith("Added")) expanded.add(id)
                renderList()
                if (result.startsWith("Added")) scroller.post { scroller.smoothScrollTo(0, listView.top) }
            }
        }.start()
    }

    private fun regenerate(s: CustomSticker) {
        if (busy) return
        busy = true
        status.text = "Getting other ways to say \"${s.caption}\"…"
        Thread {
            val (v, err) = expand(s.labels, s.meaning)
            val expansions = v.expansions
            if (err == null) {
                val updated = s.copy(expansions = v.expansions, negatives = v.negatives)
                CustomStickers.save(this, CustomStickers.load(this).map { if (it.id == s.id) updated else it })
                Engine.worker.execute { Engine.matcher?.addSticker(updated) }
            }
            runOnUiThread {
                busy = false
                status.text = if (err == null) "\"${s.caption}\" now has ${expansions.size} other ways to say it"
                else "Couldn't get other ways to say it: $err. \"${s.caption}\" keeps what it had."
                renderList()
            }
        }.start()
    }

    private fun confirmDelete(s: CustomSticker) {
        android.app.AlertDialog.Builder(this)
            .setTitle("Delete \"${s.caption}\"?")
            .setMessage("This removes the sticker and everything it learned. It can't be undone.")
            .setPositiveButton("Delete") { _, _ -> delete(s) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // change a sticker's words or meaning, then get new "ways to say it" for the new words
    private fun editWords(s: CustomSticker) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(fieldLabel("Your words for it (separate several with commas)"))
        val labels = edit("e.g. we're so back").apply { setText(s.labels.joinToString(", ")) }
        box.addView(labels)
        box.addView(fieldLabel("What it means to you (optional)"))
        val meaning = edit("").apply { setText(s.meaning) }
        box.addView(meaning)
        android.app.AlertDialog.Builder(this)
            .setTitle("Edit \"${s.caption}\"")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val newLabels = labels.text.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                if (newLabels.isEmpty()) return@setPositiveButton run { status.text = "A sticker needs at least one word or phrase" }
                val updated = s.copy(labels = newLabels, meaning = meaning.text.toString().trim())
                CustomStickers.save(this, CustomStickers.load(this).map { if (it.id == s.id) updated else it })
                Engine.worker.execute { Engine.matcher?.addSticker(updated) }
                renderList()
                regenerate(updated) // the old ways to say it described the old words
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun delete(s: CustomSticker) {
        CustomStickers.save(this, CustomStickers.load(this).filter { it.id != s.id })
        CustomStickers.imageFile(this, s.id).delete()
        Engine.worker.execute { Engine.matcher?.removeSticker(s.id) }
        status.text = "Deleted \"${s.caption}\""
        renderList()
    }

    // returns (variants, error message or null)
    private fun expand(labels: List<String>, meaning: String): Pair<Variants, String?> = try {
        CustomStickers.requestExpansions(this, labels, meaning) to null
    } catch (e: Exception) {
        Variants(emptyList(), emptyList()) to "the laptop server (${CustomStickers.serverUrl(this)}) isn't reachable"
    }

    // stickers whose details are open
    private val expanded = HashSet<String>()

    // one entry in the list: a sticker added on the phone, or a sample sticker that came with the app
    private class Entry(val id: String, val labels: List<String>, val meaning: String, val expansions: List<String>, val negatives: List<String>, val custom: CustomSticker?)

    private fun sampleStickers(): List<Entry> = runCatching {
        val arr = org.json.JSONArray(assets.open("stickers.json").bufferedReader().readText())
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            fun strings(key: String) = o.optJSONArray(key)?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()
            Entry(o.getString("id"), strings("labels").ifEmpty { listOf(o.getString("caption")) }, o.optString("meaning"), strings("expansions"), strings("negatives"), null)
        }
    }.getOrDefault(emptyList())

    private fun renderList() {
        listView.removeAllViews()
        val custom = CustomStickers.load(this).reversed().map { Entry(it.id, it.labels, it.meaning, it.expansions, it.negatives, it) }
        // one list: stickers added on the phone (newest first), then the ones that came with the app
        (custom + sampleStickers()).forEach { listView.addView(entryView(it)) }
    }

    private fun entryView(e: Entry): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            stickerImage(e.id)?.let { setImageBitmap(it) }
        }, LinearLayout.LayoutParams(dp(56), dp(56)))
        val learned = Engine.feedback?.learnedPhrases(e.id) ?: emptyList()
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        info.addView(TextView(this).apply { text = e.labels.joinToString(", "); textSize = 15f; setTypeface(typeface, Typeface.BOLD) })
        info.addView(TextView(this).apply {
            text = "${e.expansions.size} other ways to say it · ${learned.size} learned from your taps  " + if (e.id in expanded) "▲" else "▼"
            textSize = 12f
            setTextColor(Color.parseColor("#666A75"))
        })
        if (e.custom != null && e.expansions.isEmpty()) info.addView(TextView(this).apply {
            text = "Only matches your own words for now. Tap \"Get more ways to say it\" (needs the laptop server)."
            textSize = 12f
            setTextColor(Color.parseColor("#8A5A00"))
        })
        row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.setOnClickListener { if (!expanded.add(e.id)) expanded.remove(e.id); renderList() }
        box.addView(row)

        if (e.id in expanded) {
            val details = buildString {
                append("Your words: ").append(e.labels.joinToString(", ")).append("\n")
                if (e.meaning.isNotBlank()) append("Meaning: ").append(e.meaning).append("\n")
                append("\nOther ways to say it, from Claude (${e.expansions.size}):\n")
                if (e.expansions.isEmpty()) append("  none yet\n") else e.expansions.forEach { append("  • ").append(it).append("\n") }
                append("\nNot for messages like these (${e.negatives.size}):\n")
                if (e.negatives.isEmpty()) append("  none yet\n") else e.negatives.forEach { append("  • ").append(it).append("\n") }
                append("\nLearned from your taps (${learned.size}):\n")
                if (learned.isEmpty()) append("  none yet\n") else learned.forEach { append("  • ").append(it).append("\n") }
            }
            box.addView(TextView(this).apply {
                text = details.trimEnd()
                textSize = 13f
                setTextIsSelectable(true)
                setPadding(dp(66), dp(4), 0, 0)
            })
        }
        e.custom?.let { c ->
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(28), 0, 0, 0) }
            actions.addView(small(if (c.expansions.isEmpty()) "Get more ways to say it" else "Update ways to say it") { regenerate(c) })
            actions.addView(small("Edit words") { editWords(c) })
            // Delete: red, pushed to the far right, and asks first
            actions.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            actions.addView(small("Delete") { confirmDelete(c) }.apply { setTextColor(Color.parseColor("#C23B3B")) })
            box.addView(actions)
        }
        return box
    }

    private fun stickerImage(id: String): android.graphics.Bitmap? {
        val custom = CustomStickers.imageFile(this, id)
        if (custom.exists()) return BitmapFactory.decodeFile(custom.path)
        return runCatching { assets.open("stickers/$id.png").use { BitmapFactory.decodeStream(it) } }.getOrNull()
    }

    // ------------------------------------------------------------------ small view helpers
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun heading(s: String) = TextView(this).apply {
        text = s; textSize = 18f; setTypeface(typeface, Typeface.BOLD); setPadding(0, pad, 0, pad / 3)
    }
    private fun text(s: String) = TextView(this).apply { text = s; textSize = 14f; setPadding(0, pad / 3, 0, pad / 3) }
    private fun fieldLabel(s: String) = TextView(this).apply {
        text = s; textSize = 12f; setTextColor(Color.parseColor("#555A66")); setPadding(0, pad / 2, 0, 0)
    }
    private fun edit(hint: String) = EditText(this).apply { this.hint = hint; textSize = 15f }
    private fun button(s: String, onClick: () -> Unit) = Button(this).apply { text = s; isAllCaps = false; setOnClickListener { onClick() } }
    private fun small(s: String, onClick: () -> Unit) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        text = s; isAllCaps = false; textSize = 13f; setOnClickListener { onClick() }
        minWidth = 0; minimumWidth = 0; setPadding(dp(8), paddingTop, dp(8), paddingBottom) // so all actions fit on one row
    }
}
