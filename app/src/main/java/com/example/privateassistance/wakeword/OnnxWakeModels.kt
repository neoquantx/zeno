package com.example.privateassistance.wakeword

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import com.example.privateassistance.wakeword.WakeWordPipeline.Companion.EMBEDDING_SIZE
import com.example.privateassistance.wakeword.WakeWordPipeline.Companion.MEL_BINS
import com.example.privateassistance.wakeword.WakeWordPipeline.Companion.MEL_WINDOW
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** ONNX Runtime on the CPU, one thread, no busy-waiting: the detector runs all day on battery. */
class OnnxWakeModels(melModel: ByteArray, embeddingModel: ByteArray, wakeModel: ByteArray) : WakeModels {

    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(1)
        setInterOpNumThreads(1)
        setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
        addConfigEntry("session.intra_op.allow_spinning", "0")
        addConfigEntry("session.inter_op.allow_spinning", "0")
    }
    private val mel = env.createSession(melModel, options)
    private val embedder = env.createSession(embeddingModel, options)
    private val wake = env.createSession(wakeModel, options)

    override val featureFrames: Int = wakeInputFrames(wake)

    private val windowBuffer = directFloats(MEL_WINDOW * MEL_BINS)
    private val featureBuffer = directFloats(featureFrames * EMBEDDING_SIZE)
    private var samplesBuffer = directFloats(0)

    override fun melspectrogram(samples: FloatArray, count: Int): FloatArray {
        if (samplesBuffer.capacity() < count) samplesBuffer = directFloats(count)
        samplesBuffer.clear()
        samplesBuffer.put(samples, 0, count)
        samplesBuffer.flip()
        return run(mel, samplesBuffer, longArrayOf(1, count.toLong()))
    }

    override fun embedding(window: FloatArray): FloatArray {
        windowBuffer.clear()
        windowBuffer.put(window)
        windowBuffer.flip()
        return run(embedder, windowBuffer, longArrayOf(1, MEL_WINDOW.toLong(), MEL_BINS.toLong(), 1))
    }

    override fun score(features: FloatArray): Float {
        featureBuffer.clear()
        featureBuffer.put(features)
        featureBuffer.flip()
        return run(wake, featureBuffer, longArrayOf(1, featureFrames.toLong(), EMBEDDING_SIZE.toLong()))[0]
    }

    override fun close() {
        wake.close()
        embedder.close()
        mel.close()
        options.close()
    }

    private fun run(session: OrtSession, input: FloatBuffer, shape: LongArray): FloatArray =
        OnnxTensor.createTensor(env, input, shape).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                val out = (result.get(0) as OnnxTensor).floatBuffer
                FloatArray(out.remaining()).also { out.get(it) }
            }
        }

    companion object {
        private const val ASSET_DIR = "wakeword"

        /** The wake-word model is the one swappable file: replace assets/wakeword/zeno.onnx and rebuild. */
        fun fromAssets(context: Context): OnnxWakeModels {
            fun read(name: String) = context.assets.open("$ASSET_DIR/$name").use { it.readBytes() }
            return OnnxWakeModels(read("melspectrogram.onnx"), read("embedding_model.onnx"), read("zeno.onnx"))
        }

        private fun wakeInputFrames(session: OrtSession): Int {
            val shape = (session.inputInfo.values.first().info as TensorInfo).shape
            require(shape.size == 3 && shape[2] == EMBEDDING_SIZE.toLong() && shape[1] > 0) {
                "zeno.onnx must take [1, frames, $EMBEDDING_SIZE] embeddings, but takes ${shape.contentToString()}"
            }
            return shape[1].toInt()
        }

        private fun directFloats(count: Int): FloatBuffer =
            ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    }
}
