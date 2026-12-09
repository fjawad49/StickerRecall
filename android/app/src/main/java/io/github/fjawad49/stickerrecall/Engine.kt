package io.github.fjawad49.stickerrecall

import android.content.Context
import java.util.concurrent.Executors

// Loads the model + stickers once per app process and shares them between the keyboard and the
// setup screen. All model work happens on one background thread so typing never freezes.
object Engine {
    val worker = Executors.newSingleThreadExecutor()

    @Volatile var feedback: Feedback? = null
        private set
    @Volatile var embedder: Embedder? = null
        private set
    @Volatile var matcher: Matcher? = null
        private set
    @Volatile var loadMs: Long = 0
        private set
    @Volatile var error: String? = null
        private set

    val ready get() = matcher != null

    // starts loading in the background (safe to call many times); onReady runs on the worker thread
    fun load(context: Context, onReady: (() -> Unit)? = null) {
        val app = context.applicationContext
        worker.execute {
            if (matcher == null && error == null) {
                try {
                    val t0 = System.currentTimeMillis()
                    val fb = Feedback(app)
                    val emb = Embedder(app)
                    val m = Matcher(app, emb, fb)
                    feedback = fb
                    embedder = emb
                    matcher = m
                    loadMs = System.currentTimeMillis() - t0
                } catch (e: Throwable) {
                    error = e.toString()
                }
            }
            onReady?.invoke()
        }
    }

    // after "reset learning", the matcher must be rebuilt without the learned phrases
    fun reload(context: Context, onReady: (() -> Unit)? = null) {
        worker.execute {
            matcher = null
            embedder = null
            feedback = null
            error = null
        }
        load(context, onReady)
    }
}
