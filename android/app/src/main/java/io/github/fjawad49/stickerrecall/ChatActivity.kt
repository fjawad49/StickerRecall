package io.github.fjawad49.stickerrecall

import android.app.Activity
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat

// A small mock group chat for demos (like the web prototype). The emulator can't send picture
// messages (no MMS), so this screen accepts stickers from the keyboard and shows them as bubbles.
open class ChatActivity : Activity() {
    companion object {
        // tells the keyboard to show the sticker grid (only in the too-late demo)
        const val BROWSE_DEMO = "io.github.fjawad49.stickerrecall.browseDemo"

        // the keyboard runs in the same app, so its Undo can take back the last sticker sent here
        var undoLastSticker: (() -> Unit)? = null

        // true while the too-late demo is on screen (more reliable than BROWSE_DEMO, which Android
        // drops when it restarts the text box, e.g. when typing with the laptop keyboard)
        var tooLateOnScreen = false
    }

    private var lastSticker: android.view.View? = null
    private val pendingReplies = ArrayList<Runnable>()

    // false = the normal demo chat; TooLateDemoActivity sets it to true
    protected open val tooLateDemo = false
    private var tooLateStarted = false

    private val main = Handler(Looper.getMainLooper())
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    // scripted replies: each sticker you send plays the next batch (who, message)
    private val script = listOf(
        listOf("Jordan" to "bro 💀💀", "Maya" to "wow ok thanks for the support 🙄", "Sam" to "nah he's right tho 😂"),
        listOf("Maya" to "I'm actually so sad rn", "Jordan" to "you can retake it next month, we move", "Sam" to "pizza tonight to cheer you up?"),
        listOf("Maya" to "omg yes 🍕", "Jordan" to "love you guys fr"),
    )
    private var nextBatch = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Besties"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        scroll = ScrollView(this).apply { addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(10))
        }
        input = StickerEditText(this) { uri -> onSticker(uri) }.apply {
            hint = "Message"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            background = pill(Color.parseColor("#F0F1F4"))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnEditorActionListener { _, action, _ -> if (action == EditorInfo.IME_ACTION_SEND) { sendText(); true } else false }
        }
        bar.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(Button(this).apply { text = "↑"; setOnClickListener { sendText() } }, LinearLayout.LayoutParams(dp(56), dp(48)))
        root.addView(bar)
        setContentView(root)

        // same starting point as the presentation storyboard
        addText("Maya", "guys I just failed my driving test 😭", outgoing = false)

        if (tooLateDemo) {
            input.privateImeOptions = BROWSE_DEMO // keyboard shows the ☺ sticker grid
            input.setOnFocusChangeListener { _, focused -> if (focused) startTooLateScript() }
        }
    }

    // too-late demo: the chat keeps moving while you scroll for a sticker
    private fun startTooLateScript() {
        if (tooLateStarted) return
        tooLateStarted = true
        listOf(
            2500L to ("Jordan" to "LMAOOO"),
            5000L to ("Sam" to "again?? 😭"),
            8000L to ("Maya" to "ok anyway who's down for pizza tonight 🍕"),
            10500L to ("Jordan" to "I'm in"),
            12500L to ("Sam" to "same, 7pm?"),
        ).forEach { (delay, msg) -> main.postDelayed({ addText(msg.first, msg.second, outgoing = false) }, delay) }
    }

    private fun sendText() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        addText(null, t, outgoing = true)
        input.setText("")
    }

    override fun onResume() {
        super.onResume()
        undoLastSticker = { undoSticker() }
        tooLateOnScreen = tooLateDemo
    }

    override fun onPause() {
        super.onPause()
        undoLastSticker = null
        tooLateOnScreen = false
    }

    private fun onSticker(uri: Uri) {
        val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return
        val view = ImageView(this).apply { setImageBitmap(bmp); adjustViewBounds = true }
        list.addView(view, LinearLayout.LayoutParams(dp(130), dp(130)).apply { gravity = Gravity.END; topMargin = dp(6) })
        lastSticker = view
        scrollDown()
        pendingReplies.forEach { main.removeCallbacks(it) }
        pendingReplies.clear()
        if (tooLateDemo) { // the sticker arrives after everyone moved on
            reply(1200, "Maya", "...we're talking about pizza now 💀", advance = false)
            reply(2600, "Jordan", "too late bro 😭", advance = false)
            return
        }
        // friends react, one message every ~1.4 s, so the demo feels like a real chat
        if (nextBatch < script.size) {
            script[nextBatch].forEachIndexed { i, (who, msg) -> reply(1200L + i * 1400L, who, msg, advance = i == 0) }
        }
    }

    // a scripted reply that Undo can still cancel (the first one moves the script forward)
    private fun reply(delay: Long, who: String, msg: String, advance: Boolean) {
        val r = Runnable {
            if (advance) nextBatch++
            addText(who, msg, outgoing = false)
        }
        pendingReplies.add(r)
        main.postDelayed(r, delay)
    }

    // the keyboard's Undo: remove the sticker; friends only "un-reply" if they haven't answered yet
    private fun undoSticker() {
        lastSticker?.let { list.removeView(it) }
        lastSticker = null
        pendingReplies.forEach { main.removeCallbacks(it) }
        pendingReplies.clear()
    }

    private fun addText(who: String?, text: String, outgoing: Boolean) {
        if (who != null) list.addView(TextView(this).apply {
            this.text = who
            textSize = 11f
            setTextColor(Color.parseColor("#7A7F8A"))
            setPadding(dp(10), dp(8), 0, dp(2))
        })
        list.addView(TextView(this).apply {
            this.text = text
            textSize = 16f
            setTextColor(if (outgoing) Color.WHITE else Color.parseColor("#1C1D21"))
            background = pill(if (outgoing) Color.parseColor("#2F6BFF") else Color.parseColor("#F0F1F4"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = if (outgoing) Gravity.END else Gravity.START
            topMargin = dp(4)
        })
        scrollDown()
    }

    // smoothScrollTo, not fullScroll(FOCUS_DOWN): fullScroll also moves focus off the text box,
    // which disconnects the keyboard every time a new message arrives
    private fun scrollDown() = scroll.post { scroll.smoothScrollTo(0, list.height) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun pill(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(18).toFloat() }
}

// A text box that tells keyboards it accepts images, and hands received stickers to onSticker.
class StickerEditText(context: Context, private val onSticker: (Uri) -> Unit) : EditText(context) {
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val ic = super.onCreateInputConnection(outAttrs) ?: return null
        EditorInfoCompat.setContentMimeTypes(outAttrs, arrayOf("image/png", "image/gif", "image/jpeg"))
        return InputConnectionCompat.createWrapper(ic, outAttrs) { info, flags, _ ->
            try {
                if (flags and InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0) info.requestPermission()
                onSticker(info.contentUri)
                info.releasePermission()
                true
            } catch (e: Exception) {
                false
            }
        }
    }
}

// Separate "Too-late demo" screen for the presentation's slide 1 recording: same chat, but the
// keyboard shows a sticker grid and the friends keep texting while you scroll.
class TooLateDemoActivity : ChatActivity() {
    override val tooLateDemo = true
}
