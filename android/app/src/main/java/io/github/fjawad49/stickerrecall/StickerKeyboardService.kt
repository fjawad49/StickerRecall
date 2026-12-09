package io.github.fjawad49.stickerrecall

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import java.io.File

// The StickerRecall keyboard: a simple QWERTY keyboard with a sticker suggestion strip on top.
// While you type, the on-device matcher suggests up to 3 stickers. Tapping one sends it as an image
// (in apps that accept images from keyboards, like Google Messages) and teaches the feedback loop.
class StickerKeyboardService : InputMethodService() {
    private val main = Handler(Looper.getMainLooper())
    private val refreshRunnable = Runnable { refresh() }

    private lateinit var strip: LinearLayout
    private lateinit var stripItems: LinearLayout
    private lateinit var status: TextView
    private lateinit var statusAction: TextView // "Undo" / "Show" next to the status text
    private lateinit var dismissBtn: TextView
    private lateinit var addBtn: ImageView
    private lateinit var keysArea: LinearLayout

    // Undo for the last send or dismiss, shown in the strip for a few seconds
    private var undoText: String? = null
    private var undoAction: (() -> Unit)? = null
    private val clearUndo = Runnable { undoText = null; undoAction = null; if (shown.isEmpty()) render(emptyList()) }
    private var beforeDismiss: Feedback.Snapshot? = null

    private var shift = false
    private var symbols = false
    private var dismissed = false // user closed the strip for this message
    private var browsing = false // sticker list open (☺)
    private var shown: List<Suggestion> = emptyList()
    private var requestSeq = 0
    private val bitmaps = HashMap<String, Bitmap?>()

    override fun onCreate() {
        super.onCreate()
        Engine.load(this) { main.post { scheduleRefresh() } }
    }

    // ------------------------------------------------------------------ layout
    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E9ECF1"))
        }

        // suggestion strip
        strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(2), dp(4), dp(2))
            setBackgroundColor(Color.parseColor("#F6F7F9"))
        }
        stripItems = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        status = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#7A7F8A"))
            setPadding(dp(8), 0, 0, 0)
        }
        statusAction = TextView(this).apply {
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#2F6BFF"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        dismissBtn = TextView(this).apply {
            text = "✕"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#7A7F8A"))
            contentDescription = "Hide suggestions for this message"
            setOnClickListener { dismissSuggestions() }
        }
        // sticker icon = open my sticker list (with a ＋ tile to add a new sticker)
        addBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_sticker)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "My stickers"
            setOnClickListener { browsing = true; renderKeys() }
        }
        strip.addView(stripItems, LinearLayout.LayoutParams(0, dp(40), 1f))
        strip.addView(addBtn, LinearLayout.LayoutParams(dp(32), dp(32)))
        strip.addView(dismissBtn, LinearLayout.LayoutParams(dp(32), dp(32)))
        root.addView(strip)
        stripItems.addView(status)

        keysArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(3), dp(4), dp(3), dp(8))
        }
        root.addView(keysArea)
        renderKeys()
        render(emptyList())
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        demoField = info?.privateImeOptions?.contains(ChatActivity.BROWSE_DEMO) == true
        dismissed = false
        symbols = false
        browsing = false
        updateAutoShift()
        renderKeys() // also hides the suggestion strip in the too-late demo (a normal keyboard without StickerRecall)
        scheduleRefresh()
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (!symbols) updateAutoShift() // e.g. back to lowercase after the first letter
        scheduleRefresh() // text changed: update suggestions
    }

    // ------------------------------------------------------------------ suggestions
    private fun currentText(): String =
        currentInputConnection?.getTextBeforeCursor(300, 0)?.toString() ?: ""

    private fun scheduleRefresh() {
        main.removeCallbacks(refreshRunnable)
        main.postDelayed(refreshRunnable, 120) // wait for typing to pause briefly
    }

    private fun refresh() {
        if (!::stripItems.isInitialized) return
        if (browseDemo()) return // no suggestions in the too-late demo
        val text = currentText()
        if (text.isBlank()) dismissed = false
        val matcher = Engine.matcher
        if (matcher == null || text.isBlank() || dismissed) return render(emptyList())
        val seq = ++requestSeq
        Engine.worker.execute {
            val results = try { matcher.rank(text) } catch (e: Throwable) { emptyList() }
            main.post { if (seq == requestSeq) render(results) } // ignore stale results
        }
    }

    private fun render(results: List<Suggestion>) {
        shown = results
        stripItems.removeAllViews()
        if (results.isEmpty()) {
            // what the strip says when there are no stickers, plus an Undo/Show button if there's one
            var action: Pair<String, () -> Unit>? = null
            status.text = when {
                undoText != null -> undoText.also { action = "Undo" to { undoAction?.invoke() } }
                dismissed && currentText().isNotBlank() -> "Suggestions hidden for this message".also { action = "Show" to { undoDismiss() } }
                Engine.error != null -> "StickerRecall: suggestions unavailable (model failed to load)"
                !Engine.ready -> "StickerRecall: getting suggestions ready…"
                else -> "StickerRecall · type to get sticker suggestions"
            }
            stripItems.addView(status)
            action?.let { (label, run) ->
                statusAction.text = label
                statusAction.setOnClickListener { run() }
                stripItems.addView(statusAction)
            }
            dismissBtn.visibility = View.INVISIBLE
            return
        }
        val showScores = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("show_scores", false)
        results.forEach { s ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(2), dp(4), dp(2))
                background = rounded(Color.WHITE, dp(8).toFloat(), null) // no highlight: nothing is pre-selected
                contentDescription = "Send sticker: ${s.sticker.caption}"
                setOnClickListener { sendSticker(s.sticker) }
            }
            val art: View = stickerBitmap(s.sticker.id)?.let { bmp ->
                ImageView(this).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_CENTER }
            } ?: TextView(this).apply { text = s.sticker.emoji; textSize = 30f; gravity = Gravity.CENTER }
            item.addView(art, LinearLayout.LayoutParams(dp(if (showScores) 24 else 32), dp(if (showScores) 24 else 32)))
            if (showScores) {
                item.addView(TextView(this).apply {
                    text = "%.2f · %s".format(s.score, s.phrase)
                    textSize = 9f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#555A66"))
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            // with match details, the 3 chips share the strip equally so no caption gets cut off at the edge
            val lp = if (showScores) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            else LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
            stripItems.addView(item, lp.apply { marginEnd = dp(6) })
        }
        if (showScores) repeat(3 - results.size) { stripItems.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
        dismissBtn.visibility = View.VISIBLE
    }

    private fun showUndo(text: String, action: () -> Unit) {
        undoText = text
        undoAction = { main.removeCallbacks(clearUndo); undoText = null; undoAction = null; action() }
        main.removeCallbacks(clearUndo)
        main.postDelayed(clearUndo, 6000)
    }

    // opens "My stickers" with the typed text filled in as the label; it comes back here when done
    private fun openAddSticker() {
        val typed = TextUtil.queryParts(currentText()).lastOrNull()?.take(60) ?: ""
        startActivity(Intent(this, StickersActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(StickersActivity.EXTRA_LABEL, typed)
            .putExtra(StickersActivity.EXTRA_FROM_KEYBOARD, true))
    }

    // ✕: hide suggestions for this message (small penalty for the shown stickers); "Show" undoes it
    private fun dismissSuggestions() {
        beforeDismiss = Engine.feedback?.snapshot()
        Engine.feedback?.recordDismiss(shown.map { it.sticker.id })
        dismissed = true
        render(emptyList())
    }

    private fun undoDismiss() {
        beforeDismiss?.let { Engine.feedback?.restore(it) }
        beforeDismiss = null
        dismissed = false
        refresh()
    }

    // tapping a suggestion: the sticker replaces the typed text, and the feedback loop learns from it.
    // "Undo" (for 6 s) takes the sticker back in the demo chat, restores the text and undoes the learning.
    private fun sendSticker(sticker: Sticker, learn: Boolean = true) {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo ?: return
        val typed = currentText()
        val before = Engine.feedback?.snapshot()
        var learned: String? = null

        if (learn) {
            learned = Engine.feedback?.recordInsert(sticker.id, typed)
            val matcher = Engine.matcher
            val phrase = learned
            if (phrase != null && matcher != null) Engine.worker.execute { matcher.addPhrase(sticker.id, phrase) }
        }

        val uri = FileProvider.getUriForFile(this, "$packageName.stickers", stickerFile(sticker))
        val accepts = EditorInfoCompat.getContentMimeTypes(info).any { ClipDescription.compareMimeTypes("image/png", it) }
        if (accepts) {
            val content = InputContentInfoCompat(uri, ClipDescription(sticker.caption, arrayOf("image/png")), null)
            val ok = InputConnectionCompat.commitContent(ic, info, content, InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
            // the sticker replaces the typed text, but only if the app actually took the sticker
            if (ok && typed.isNotEmpty()) ic.deleteSurroundingText(typed.length, 0)
            if (ok) {
                rememberRecent(sticker.id)
                val phrase = learned
                showUndo("Sticker sent") {
                    ChatActivity.undoLastSticker?.invoke()
                    forgetRecent(sticker.id)
                    before?.let { Engine.feedback?.restore(it) }
                    if (phrase != null) Engine.matcher?.let { m -> Engine.worker.execute { m.removePhrase(sticker.id, phrase) } }
                    if (typed.isNotEmpty()) currentInputConnection?.commitText(typed, 1)
                    scheduleRefresh()
                }
            }
        } else {
            // this app doesn't accept images from keyboards: copy the sticker so it can be pasted
            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newUri(contentResolver, sticker.caption, uri))
            Toast.makeText(this, "This app doesn't accept keyboard stickers. Sticker copied, long-press to paste.", Toast.LENGTH_LONG).show()
        }
        dismissed = false
        render(emptyList())
    }

    // sticker image from assets/stickers/<id>.png (or files/custom/<id>.png for stickers added on the phone), or null if there's none
    private fun stickerBitmap(id: String): Bitmap? = bitmaps.getOrPut(id) {
        val custom = CustomStickers.imageFile(this, id)
        if (custom.exists()) return@getOrPut BitmapFactory.decodeFile(custom.path)
        try { assets.open("stickers/$id.png").use { BitmapFactory.decodeStream(it) } } catch (e: Exception) {
            // extra memes that only exist for the too-late demo grid
            try { assets.open("stickers_extra/$id.png").use { BitmapFactory.decodeStream(it) } } catch (e: Exception) { null }
        }
    }

    // a PNG file other apps can read (via FileProvider); emoji stickers are drawn into a PNG
    private fun stickerFile(sticker: Sticker): File {
        val dir = File(cacheDir, "stickers").apply { mkdirs() }
        val file = File(dir, "${sticker.id}.png")
        if (file.exists()) return file
        val bmp = stickerBitmap(sticker.id) ?: Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also { b ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 190f; textAlign = Paint.Align.CENTER }
            Canvas(b).drawText(sticker.emoji, 128f, 128f - (paint.descent() + paint.ascent()) / 2, paint)
        }
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    // ------------------------------------------------------------------ keys
    private fun renderKeys() {
        if (!::keysArea.isInitialized) return
        keysArea.removeAllViews()
        // no suggestions while browsing the grid, or anywhere in the too-late demo
        strip.visibility = if (browsing || browseDemo()) View.GONE else View.VISIBLE
        if (browsing) return renderGrid()
        if (!symbols) {
            addRow(letters("qwertyuiop"))
            addRow(letters("asdfghjkl"), sidePadding = 0.5f)
            addRow(listOf(Key(if (shift) "⬆" else "⇧", 1.5f, special = true) { toggleShift() }) + letters("zxcvbnm") + backspaceKey())
            addRow(bottomRow("?123"))
        } else {
            addRow(chars("1234567890"))
            addRow(chars("@#\$_&-+()/"))
            addRow(chars("%*\"':;!?") + backspaceKey())
            addRow(bottomRow("ABC"))
        }
    }

    private class Key(val label: String, val weight: Float = 1f, val special: Boolean = false, val repeat: Boolean = false, val action: () -> Unit)

    private fun letters(s: String) = s.map { c ->
        val label = if (shift) c.uppercaseChar().toString() else c.toString()
        Key(label) { typeText(label) }
    }

    private fun chars(s: String) = s.map { c -> Key(c.toString()) { typeText(c.toString()) } }

    private fun backspaceKey() = Key("⌫", 1.5f, special = true, repeat = true) {
        currentInputConnection?.let { ic ->
            if (!ic.getSelectedText(0).isNullOrEmpty()) ic.commitText("", 1) else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    private fun bottomRow(modeLabel: String): List<Key> {
        val modeKey = Key(modeLabel, 1.5f, special = true) { symbols = !symbols; renderKeys() }
        val rest = listOf(
            Key(",") { typeText(",") },
            Key("space", if (browseDemo()) 4f else 5f) { typeText(" ") },
            Key(".") { typeText(".") },
            Key("⏎", 1.5f, special = true) { pressEnter() },
        )
        // the ☺ sticker-grid key only exists in the too-late demo chat
        return if (browseDemo()) listOf(modeKey, Key("☺", special = true) { browsing = true; renderKeys() }) + rest
        else listOf(modeKey) + rest
    }

    // ------------------------------------------------------------------ sticker list (☺)
    // set from the EditorInfo passed to onStartInputView (currentInputEditorInfo can still be the old field there)
    private var demoField = false
    private fun browseDemo() = demoField || ChatActivity.tooLateOnScreen

    private fun renderGrid() {
        if (browseDemo()) return renderDemoGrid()
        // my sticker list: recently sent first, then ＋, stickers I added (newest first), and the sample stickers
        val all = Engine.matcher?.stickers ?: emptyList()
        val byId = all.associateBy { it.id }
        val recent = recentIds().mapNotNull { byId[it] }
        val mine = all.filter { it.id.startsWith("custom-") }.reversed()
        val cells: List<Sticker?> = listOf(null) + mine + (all - mine.toSet()) // null = the ＋ tile

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun header(t: String) = grid.addView(TextView(this).apply {
            text = t
            textSize = 12f
            setTextColor(Color.parseColor("#7A7F8A"))
            setPadding(dp(8), dp(6), 0, 0)
        })
        if (recent.isNotEmpty()) {
            header("Recent")
            addGridRows(grid, recent)
            header("All stickers")
        }
        addGridRows(grid, cells)
        keysArea.addView(android.widget.ScrollView(this).apply { addView(grid) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(196)))
        addRow(listOf(Key("ABC", special = true) { browsing = false; renderKeys() }))
    }

    // last 8 stickers sent, newest first (for the Recent row)
    private fun recentIds(): List<String> =
        getSharedPreferences("settings", MODE_PRIVATE).getString("recent", "")!!.split(",").filter { it.isNotEmpty() }

    private fun rememberRecent(id: String) {
        val list = (listOf(id) + recentIds().filter { it != id }).take(8)
        getSharedPreferences("settings", MODE_PRIVATE).edit().putString("recent", list.joinToString(",")).apply()
    }

    private fun forgetRecent(id: String) {
        getSharedPreferences("settings", MODE_PRIVATE).edit().putString("recent", recentIds().filter { it != id }.joinToString(",")).apply()
    }

    private fun addGridRows(grid: LinearLayout, cells: List<Sticker?>) {
        cells.chunked(4).forEach { rowStickers ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowStickers.forEach { s ->
                val cell = if (s == null) TextView(this).apply {
                    text = "＋"
                    textSize = 30f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#2F6BFF"))
                    background = rounded(Color.WHITE, dp(10).toFloat(), Color.parseColor("#2F6BFF"))
                    contentDescription = "Add a sticker"
                    setOnClickListener { browsing = false; renderKeys(); openAddSticker() }
                } else (stickerBitmap(s.id)?.let { bmp -> ImageView(this).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_CENTER } }
                    ?: TextView(this).apply { text = s.emoji; textSize = 32f; gravity = Gravity.CENTER }).apply {
                    contentDescription = "Send sticker: ${s.caption}"
                    setOnClickListener { browsing = false; renderKeys(); sendSticker(s, learn = false) }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(64), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
                if (s != null) cell.setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            repeat(4 - rowStickers.size) { row.addView(View(this), LinearLayout.LayoutParams(0, dp(64), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }) }
            grid.addView(row)
        }
    }

    // too-late demo: a long scrollable grid, demo-only extra memes first, then the real stickers
    private fun renderDemoGrid() {
        val extras = (assets.list("stickers_extra") ?: emptyArray()).sorted()
            .map { Sticker(it.removeSuffix(".png"), "🖼️", "meme") }
        val others = extras + (Engine.matcher?.stickers ?: emptyList())
        // put the Grim Reaper ("you're cooked") in the last row, so finding it takes the longest scroll
        val reaper = others.filter { it.id == "youre-cooked" }
        val rest = others - reaper.toSet()
        val all = rest.dropLast(2) + reaper + rest.takeLast(2)

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        all.chunked(4).forEach { rowStickers ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowStickers.forEach { s ->
                val cell = stickerBitmap(s.id)?.let { bmp -> ImageView(this).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_CENTER } }
                    ?: TextView(this).apply { text = s.emoji; textSize = 32f; gravity = Gravity.CENTER }
                cell.setPadding(dp(6), dp(6), dp(6), dp(6))
                cell.setOnClickListener { browsing = false; renderKeys(); sendSticker(s, learn = false) }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(64), 1f))
            }
            repeat(4 - rowStickers.size) { row.addView(View(this), LinearLayout.LayoutParams(0, dp(64), 1f)) }
            grid.addView(row)
        }
        keysArea.addView(android.widget.ScrollView(this).apply { addView(grid) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(196)))
        addRow(listOf(Key("ABC", special = true) { browsing = false; renderKeys() }))
    }

    private fun typeText(s: String) {
        currentInputConnection?.commitText(s, 1)
        if (shift && !symbols) {
            shift = false
            renderKeys()
        }
        if (s == " ") updateAutoShift()
    }

    private fun toggleShift() {
        shift = !shift
        renderKeys()
    }

    // capitalize at the start of a sentence, if the text field asks for it
    private fun updateAutoShift() {
        val info = currentInputEditorInfo ?: return
        val caps = currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0
        val newShift = caps != 0
        if (newShift != shift) {
            shift = newShift
            renderKeys()
        }
    }

    private fun pressEnter() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnterAction = ((info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (!noEnterAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            ic.commitText("\n", 1)
        }
    }

    private fun addRow(keys: List<Key>, sidePadding: Float = 0f) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (sidePadding > 0) row.addView(View(this), LinearLayout.LayoutParams(0, dp(44), sidePadding))
        for (k in keys) row.addView(keyView(k), LinearLayout.LayoutParams(0, dp(44), k.weight).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        if (sidePadding > 0) row.addView(View(this), LinearLayout.LayoutParams(0, dp(44), sidePadding))
        keysArea.addView(row)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun keyView(k: Key): TextView = TextView(this).apply {
        text = k.label
        gravity = Gravity.CENTER
        textSize = if (k.label.length > 1 && k.label != "space") 15f else 21f
        if (k.label == "space") textSize = 14f
        setTextColor(Color.parseColor("#1C1D21"))
        typeface = Typeface.DEFAULT
        background = rounded(if (k.special) Color.parseColor("#C9CED8") else Color.WHITE, dp(7).toFloat(), null)
        if (k.repeat) {
            // hold backspace to keep deleting
            val repeater = object : Runnable {
                override fun run() { k.action(); main.postDelayed(this, 60) }
            }
            setOnTouchListener { v, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); k.action(); main.postDelayed(repeater, 400) }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> main.removeCallbacks(repeater)
                }
                true
            }
        } else {
            setOnClickListener { v -> v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); k.action() }
        }
    }

    // ------------------------------------------------------------------ helpers
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(fill: Int, radius: Float, stroke: Int?) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radius
        if (stroke != null) setStroke(dp(2), stroke)
    }
}
