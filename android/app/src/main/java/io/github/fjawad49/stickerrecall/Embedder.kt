package io.github.fjawad49.stickerrecall

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import java.nio.LongBuffer
import kotlin.math.sqrt

// Runs all-MiniLM-L6-v2 on the phone (ONNX Runtime) and turns text into a 384-number vector.
// Same model file as the web app, same mean pooling + normalization as transformers.js.
class Embedder(context: Context) {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val tokenizer: BertTokenizer

    init {
        // ONNX Runtime needs a real file, so copy the model out of the APK once
        val modelFile = File(context.filesDir, "model.onnx")
        val assetSize = context.assets.openFd("model.onnx").use { it.length }
        if (!modelFile.exists() || modelFile.length() != assetSize) {
            context.assets.open("model.onnx").use { input -> modelFile.outputStream().use { input.copyTo(it) } }
        }
        session = env.createSession(modelFile.absolutePath, OrtSession.SessionOptions())

        val vocab = HashMap<String, Int>(32000)
        context.assets.open("vocab.txt").bufferedReader().useLines { lines ->
            lines.forEachIndexed { i, token -> vocab[token] = i }
        }
        tokenizer = BertTokenizer(vocab)
    }

    @Synchronized
    fun embed(text: String): FloatArray {
        val ids = tokenizer.encode(text)
        val n = ids.size
        val shape = longArrayOf(1, n.toLong())
        val data = mapOf(
            "input_ids" to LongArray(n) { ids[it].toLong() },
            "attention_mask" to LongArray(n) { 1L },
            "token_type_ids" to LongArray(n) { 0L },
        )
        val inputs = session.inputNames.associateWith { name ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(data.getValue(name)), shape)
        }
        try {
            session.run(inputs).use { result ->
                @Suppress("UNCHECKED_CAST")
                val hidden = (result.get(0).value as Array<Array<FloatArray>>)[0] // [tokens][384]
                val dim = hidden[0].size
                val out = FloatArray(dim)
                for (tok in hidden) for (d in 0 until dim) out[d] += tok[d] // mean pooling
                var norm = 0f
                for (d in 0 until dim) {
                    out[d] = out[d] / n.toFloat()
                    norm += out[d] * out[d]
                }
                norm = sqrt(norm).coerceAtLeast(1e-12f)
                for (d in 0 until dim) out[d] /= norm // normalize, so dot product = cosine
                return out
            }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }
}
