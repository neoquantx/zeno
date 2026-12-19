package com.example.privateassistance.wakeword

import kotlin.math.log10

/**
 * The three openWakeWord networks. Implementations run them; [WakeWordPipeline] owns all streaming state.
 * Arrays are flat, row-major.
 */
interface WakeModels : AutoCloseable {
    /** How many embeddings the wake-word model looks at (its input is [1, featureFrames, 96]). */
    val featureFrames: Int

    /** Raw log-mel frames for the first [count] 16 kHz samples (floats in the int16 range): `frames × 32`. */
    fun melspectrogram(samples: FloatArray, count: Int): FloatArray

    /** One 96-d speech embedding for a `76 × 32` mel window. */
    fun embedding(window: FloatArray): FloatArray

    /** Wake-word probability for `featureFrames × 96` embeddings. */
    fun score(features: FloatArray): Float
}

/**
 * Streaming "Hey Zeno" scorer, reproducing openWakeWord v0.6.0 `Model.predict` fed one 80 ms chunk at a time:
 *  - mel is computed over each chunk plus the previous 480 samples (just the chunk at the very start);
 *  - mel frames are transformed `x / 10 + 2` and appended to a buffer that starts as 76 rows of ones;
 *  - each chunk adds one embedding of the newest 76 mel frames;
 *  - the embedding buffer starts with embeddings of 4 s of ±1000 noise;
 *  - the first 5 predictions are forced to 0 while the buffers fill.
 *
 * Work is done lazily from the last few chunks of audio, so a score can be skipped with nothing lost:
 * with [silenceDbfs] set, a chunk is only scored if some audio it depends on (see [receptiveChunks]) is at
 * or above that level. Skipped chunks score 0; every score that *is* computed is bit-identical to the
 * ungated pipeline, because the mel frames and embeddings it needs are filled in from the stored audio.
 * Gating never does more model work than not gating: each mel frame and embedding is computed at most once.
 */
class WakeWordPipeline(private val models: WakeModels, private val silenceDbfs: Float? = null) {

    private class Chunk {
        val audio = FloatArray(CHUNK_SAMPLES)
        /** Transformed mel frames of this chunk, `frames × 32`, once computed. */
        var mel: FloatArray? = null
        var embedding: FloatArray? = null
    }

    private val featureFrames = models.featureFrames

    /**
     * Chunks of audio one score depends on: [featureFrames] embeddings, each over 76 mel frames
     * (at most 11 chunks), each mel chunk also reading 480 samples of the chunk before it.
     */
    val receptiveChunks = featureFrames + MEL_WINDOW_CHUNKS

    private val ring = Array(featureFrames + MEL_WINDOW_CHUNKS + RING_SLACK) { Chunk() }
    private var count = 0L
    private var lastLoud = -1L
    private val melInput = FloatArray(CHUNK_SAMPLES + MEL_CONTEXT_SAMPLES)
    private val window = FloatArray(MEL_WINDOW * MEL_BINS)
    private val featureInput = FloatArray(featureFrames * EMBEDDING_SIZE)

    /** Whether the latest chunk was actually scored (false while gated by silence or warming up). */
    var lastScored = false
        private set

    /** Embeddings of the start-up noise; deterministic, so they're computed once. */
    private val noiseFeatures: List<FloatArray> by lazy { noiseEmbeddings() }

    /** Back to a fresh openWakeWord state; call whenever the audio stream restarts. */
    fun reset() {
        count = 0
        lastLoud = -1
        lastScored = false
    }

    /** Scores one 1280-sample (80 ms) chunk of 16 kHz mono PCM. */
    fun process(chunk: ShortArray): Float {
        require(chunk.size == CHUNK_SAMPLES) { "Expected $CHUNK_SAMPLES samples, got ${chunk.size}" }
        val t = count++
        val slot = ring[slotOf(t)]
        for (i in chunk.indices) slot.audio[i] = chunk[i].toFloat()
        slot.mel = null
        slot.embedding = null

        if (silenceDbfs == null || chunkDbfs(chunk) >= silenceDbfs) lastLoud = t
        // Until real audio fills every buffer, scores also reflect openWakeWord's start-up state; never skip those.
        val heard = t < receptiveChunks || (lastLoud >= 0 && t - lastLoud < receptiveChunks)
        lastScored = t >= WARMUP_PREDICTIONS && heard
        return if (lastScored) scoreAt(t) else 0f
    }

    private fun scoreAt(t: Long): Float {
        for (row in 0 until featureFrames) {
            val c = t - featureFrames + 1 + row
            val embedding = if (c < 0) noiseFeatures[(featureFrames + c).toInt()] else embeddingAt(c)
            embedding.copyInto(featureInput, row * EMBEDDING_SIZE)
        }
        return models.score(featureInput)
    }

    /** The newest 76 mel frames after chunk [c], padded with openWakeWord's initial rows of ones. */
    private fun embeddingAt(c: Long): FloatArray {
        val slot = chunkAt(c)
        slot.embedding?.let { return it }
        var filled = 0
        var k = c
        while (filled < MEL_WINDOW) {
            val frames = if (k >= 0) melAt(k) else null
            if (frames == null) {
                // Before the stream started: the rows of ones the buffer was created with.
                window.fill(1f, 0, (MEL_WINDOW - filled) * MEL_BINS)
                break
            }
            val rows = minOf(frames.size / MEL_BINS, MEL_WINDOW - filled)
            val from = frames.size - rows * MEL_BINS
            frames.copyInto(window, (MEL_WINDOW - filled - rows) * MEL_BINS, from, frames.size)
            filled += rows
            k--
        }
        return models.embedding(window).also { slot.embedding = it }
    }

    private fun melAt(k: Long): FloatArray {
        val slot = chunkAt(k)
        slot.mel?.let { return it }
        val n = if (k == 0L) {
            slot.audio.copyInto(melInput)
            CHUNK_SAMPLES
        } else {
            val previous = chunkAt(k - 1).audio
            previous.copyInto(melInput, 0, CHUNK_SAMPLES - MEL_CONTEXT_SAMPLES, CHUNK_SAMPLES)
            slot.audio.copyInto(melInput, MEL_CONTEXT_SAMPLES)
            CHUNK_SAMPLES + MEL_CONTEXT_SAMPLES
        }
        val raw = models.melspectrogram(melInput, n)
        for (i in raw.indices) raw[i] = raw[i] / 10f + 2f
        return raw.also { slot.mel = it }
    }

    private fun chunkAt(k: Long): Chunk {
        check(k >= 0 && k < count && count - k <= ring.size) { "Chunk $k is no longer buffered (at $count)" }
        return ring[slotOf(k)]
    }

    private fun slotOf(k: Long): Int = (k % ring.size).toInt()

    private fun noiseEmbeddings(): List<FloatArray> {
        val noise = startupNoise()
        val raw = models.melspectrogram(noise, noise.size)
        val frames = raw.size / MEL_BINS
        val windows = (0 until frames step MEL_STEP).filter { it + MEL_WINDOW <= frames }
        return windows.takeLast(featureFrames).map { start ->
            val w = FloatArray(MEL_WINDOW * MEL_BINS) { i -> raw[start * MEL_BINS + i] / 10f + 2f }
            models.embedding(w)
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1280
        const val MEL_CONTEXT_SAMPLES = 160 * 3
        const val MEL_BINS = 32
        const val MEL_WINDOW = 76
        const val MEL_STEP = 8
        const val EMBEDDING_SIZE = 96
        const val WARMUP_PREDICTIONS = 5
        private const val NOISE_SAMPLES = SAMPLE_RATE * 4

        /**
         * Chunks quieter than this count as silence for the gate. Android calibrates this mic source so 90 dB SPL
         * reads about -22 dBFS, putting quiet speech 2 m away near -60 dBFS (louder on its peaks) and a quiet
         * bedroom near -75 dBFS. The model hears level-independent shapes, so the margin is kept wide.
         */
        const val SILENCE_DBFS = -70f

        /** 76 mel frames reach back at most 11 chunks (8 frames each, 5 in the first), plus one for context. */
        private const val MEL_WINDOW_CHUNKS = 12
        private const val RING_SLACK = 4

        /** RMS level of a chunk in dBFS (a full-scale square wave is 0). */
        fun chunkDbfs(chunk: ShortArray): Float {
            var sum = 0.0
            for (s in chunk) sum += s.toDouble() * s
            return (10 * log10(sum / chunk.size / FULL_SCALE_POWER + 1e-12)).toFloat()
        }

        private const val FULL_SCALE_POWER = 32768.0 * 32768.0

        /**
         * 4 s of uniform noise in [-1000, 1000), standing in for openWakeWord's `np.random.randint`.
         * A fixed 64-bit LCG so the Python reference can produce the identical buffer.
         */
        fun startupNoise(): FloatArray {
            var state = NOISE_SEED
            return FloatArray(NOISE_SAMPLES) {
                state = state * LCG_MULTIPLIER + LCG_INCREMENT
                ((state ushr 33) % 2000 - 1000).toFloat()
            }
        }

        private const val NOISE_SEED = 0x5A454E4FL
        private const val LCG_MULTIPLIER = 6364136223846793005L
        private const val LCG_INCREMENT = 1442695040888963407L
    }
}

/**
 * Turns scores into wake-ups: any voice scoring at or above [threshold] fires, then nothing fires
 * for [refractoryMs].
 */
class WakeTrigger(
    var threshold: Float,
    private val refractoryMs: Long = DEFAULT_REFRACTORY_MS,
) {
    private var lastFiredAt = Long.MIN_VALUE

    fun offer(score: Float, nowMs: Long): Boolean {
        if (score < threshold) return false
        if (lastFiredAt != Long.MIN_VALUE && nowMs - lastFiredAt < refractoryMs) return false
        lastFiredAt = nowMs
        return true
    }

    fun reset() {
        lastFiredAt = Long.MIN_VALUE
    }

    companion object {
        const val DEFAULT_REFRACTORY_MS = 1500L
    }
}
