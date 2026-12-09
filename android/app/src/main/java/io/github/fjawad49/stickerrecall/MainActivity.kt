package io.github.fjawad49.stickerrecall

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray

// Setup screen: enable/switch to the keyboard, settings, and a self-test that checks the phone
// computes the same vectors and suggestions as the web version.
class MainActivity : Activity() {
    private lateinit var statusView: TextView
    private lateinit var testView: TextView
    private lateinit var enableBtn: Button
    private lateinit var switchBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val pad = (20 * resources.displayMetrics.density).toInt()

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun text(s: String, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
            text = s
            textSize = size
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, pad / 3, 0, pad / 3)
        }.also { col.addView(it) }
        fun button(s: String, onClick: () -> Unit) = Button(this).apply {
            text = s
            isAllCaps = false
            setOnClickListener { onClick() }
        }.also { col.addView(it) }

        text("StickerRecall", 24f, bold = true)
        text("A keyboard that suggests your stickers while you type, based on what you mean. Matching runs fully on this phone.")

        text("Setup", 18f, bold = true)
        enableBtn = button("1. Enable the StickerRecall keyboard") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        switchBtn = button("2. Switch to StickerRecall") { getSystemService(InputMethodManager::class.java).showInputMethodPicker() }
        button("3. Open the demo chat") { startActivity(Intent(this, ChatActivity::class.java)) }
        button("4. My stickers (add your own)") { startActivity(Intent(this, StickersActivity::class.java)) }
        text("Type e.g. \"it's over for you lmao\" and tap a suggested sticker. The demo chat works on the emulator. On a real phone it also works in Google Messages; in apps that don't accept stickers from keyboards, the sticker is copied so you can paste it.")

        text("Settings", 18f, bold = true)
        col.addView(CheckBox(this).apply {
            text = "Show why each sticker was suggested (match score + the phrase it matched)"
            isChecked = prefs.getBoolean("show_scores", false)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("show_scores", on).apply() }
        })
        button("Reset learning (taps and dismisses)") {
            Engine.feedback?.reset()
            Engine.reload(this) { runOnUiThread { updateStatus() } }
            Toast.makeText(this, "Learning reset", Toast.LENGTH_SHORT).show()
        }

        text("Status", 18f, bold = true)
        statusView = text("")
        button("Run self-test (compare with the web version)") { runSelfTest() }
        testView = text("", 12f).apply { setTextIsSelectable(true) }

        setContentView(ScrollView(this).apply { addView(col) })
        Engine.load(this) { runOnUiThread { updateStatus() } }
        updateStatus()
        // adb shell am start -n <pkg>/.MainActivity --ez selftest true  (results go to logcat too)
        if (intent.getBooleanExtra("selftest", false)) runSelfTest()
    }

    // setup steps show whether they're done (checked every time you come back to this screen)
    override fun onResume() {
        super.onResume()
        updateSetupChecks()
    }

    // the keyboard picker (step 2) is a dialog, so also check when it closes
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateSetupChecks()
    }

    private fun updateSetupChecks() {
        val enabled = getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == packageName }
        val imm = getSystemService(InputMethodManager::class.java)
        val selected = if (android.os.Build.VERSION.SDK_INT >= 34) imm.currentInputMethodInfo?.packageName == packageName
        else (Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: "").startsWith("$packageName/")
        enableBtn.text = if (enabled) "1. Enable the StickerRecall keyboard  ✓ done" else "1. Enable the StickerRecall keyboard"
        switchBtn.text = if (selected) "2. Switch to StickerRecall  ✓ done" else "2. Switch to StickerRecall"
    }

    private fun updateStatus() {
        statusView.text = when {
            Engine.error != null -> "Model failed to load: ${Engine.error}"
            !Engine.ready -> "Loading on-device model…"
            else -> "Model ready (loaded in ${Engine.loadMs} ms). ${Engine.matcher?.stickers?.size} stickers, ${Engine.feedback?.learnedCount()} learned phrases."
        }
    }

    // embeds the same messages the web code did and compares vectors and top suggestions
    private fun runSelfTest() {
        testView.text = "Running…"
        Engine.load(this) {
            val embedder = Engine.embedder
            val matcher = Engine.matcher
            val out = StringBuilder()
            if (embedder == null || matcher == null) {
                out.append("Model not loaded: ${Engine.error}")
            } else {
                val tests = JSONArray(assets.open("selftest.json").bufferedReader().readText())
                var allOk = true
                for (i in 0 until tests.length()) {
                    val t = tests.getJSONObject(i)
                    val text = t.getString("text")
                    val augmented = matcher.lexicon.augment(text)
                    val ev = t.getJSONArray("vector")
                    val expected = FloatArray(ev.length()) { ev.getDouble(it).toFloat() }
                    val t0 = System.nanoTime()
                    val vec = embedder.embed(t.getString("augmented"))
                    val ms = (System.nanoTime() - t0) / 1e6
                    val cos = TextUtil.cosine(vec, expected)
                    val r0 = System.nanoTime()
                    val got = matcher.rank(text) // the whole "find the sticker" step
                    val rankMs = (System.nanoTime() - r0) / 1e6
                    val exp = t.getJSONArray("top")
                    val expIds = List(exp.length()) { exp.getJSONObject(it).getString("id") }
                    val ok = cos > 0.999f && augmented == t.getString("augmented") && got.map { it.sticker.id } == expIds
                    allOk = allOk && ok
                    out.append(if (ok) "✓ " else "✗ ").append("\"").append(text).append("\"\n")
                    out.append(("   vector match %.5f, embed %.1f ms, find sticker %.1f ms\n").format(cos, ms, rankMs))
                    out.append("   phone: ").append(got.joinToString { "${it.sticker.id} %.2f".format(it.score) }.ifEmpty { "(none)" }).append('\n')
                    out.append("   web:   ").append(List(exp.length()) { "${exp.getJSONObject(it).getString("id")} %.2f".format(exp.getJSONObject(it).getDouble("score")) }.joinToString().ifEmpty { "(none)" }).append('\n')
                }
                out.insert(0, if (allOk) "ALL PASSED\n\n" else "SOME CHECKS FAILED (if you've tapped suggestions, reset learning first)\n\n")
            }
            Log.i("StickerRecall", "self-test:\n$out")
            runOnUiThread {
                testView.text = out
                updateStatus()
            }
        }
    }
}
