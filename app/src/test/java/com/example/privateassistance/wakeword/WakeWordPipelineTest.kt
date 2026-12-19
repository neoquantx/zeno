package com.example.privateassistance.wakeword

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Runs the real models through the Kotlin pipeline and compares every chunk with openWakeWord v0.6.0
 * (fixtures from tools/wakeword_reference.py; regenerate them whenever assets/wakeword/zeno.onnx is replaced).
 * Set ZENO_WAKE_REFERENCE_DIR to also check clips kept outside the project, such as real recordings.
 */
class WakeWordPipelineTest {

    @Test fun synthWakeMatchesOpenWakeWord() {
        val result = compare(resource("synth_wake"))
        assertTrue("peak ${result.peak}", result.peak > 0.9f)
    }

    @Test fun synthTalkMatchesOpenWakeWord() {
        val result = compare(resource("synth_talk"))
        assertTrue("peak ${result.peak}", result.peak < 0.1f)
    }

    @Test fun extraReferenceClipsMatch() {
        val dir = System.getenv("ZENO_WAKE_REFERENCE_DIR")?.let(::File)
        assumeTrue("ZENO_WAKE_REFERENCE_DIR not set", dir != null && dir.isDirectory)
        val clips = dir!!.listFiles { f -> f.name.endsWith(".scores.txt") }.orEmpty().sortedBy { it.name }
        assertTrue("no reference clips in $dir", clips.isNotEmpty())
        clips.forEach { compare(File(dir, it.name.removeSuffix(".scores.txt"))) }
    }

    @Test fun firstFivePredictionsAreZero() {
        val pipeline = WakeWordPipeline(models)
        val loud = ShortArray(WakeWordPipeline.CHUNK_SAMPLES) { if (it % 2 == 0) 12_000 else -12_000 }
        repeat(5) { assertEquals(0f, pipeline.process(loud), 0f) }
    }

    @Test fun resetGivesIdenticalScores() {
        val audio = readWav(File(resource("synth_wake").path + ".wav")).copyOf(WakeWordPipeline.CHUNK_SAMPLES * 40)
        val pipeline = WakeWordPipeline(models)
        val first = scoresOf(pipeline, audio)
        pipeline.reset()
        assertEquals(first, scoresOf(pipeline, audio))
    }

    @Test fun modelLooksAtSixteenEmbeddings() {
        assertEquals(16, models.featureFrames)
    }

    // ---- Silence gate ----

    @Test fun gateMatchesUngatedOnSilenceThenSpeech() {
        val speech = readWav(File(resource("synth_wake").path + ".wav"))
        val clip = silence(3.0) + speech + silence(2.0) + speech
        GAINS_DB.forEach { gain -> checkGate("silence then speech, $gain dB", attenuate(clip, gain), minSkipped = 0.2) }
    }

    @Test fun gateMatchesUngatedOnQuietRoomThenSpeech() {
        val speech = readWav(File(resource("synth_wake").path + ".wav"))
        val clip = roomNoise(4.0) + speech + readWav(File(resource("synth_talk").path + ".wav"))
        GAINS_DB.forEach { gain -> checkGate("room noise then speech, $gain dB", attenuate(clip, gain)) }
    }

    @Test fun gateMatchesUngatedOnRealRecordings() {
        val dir = System.getenv("ZENO_WAKE_REFERENCE_DIR")?.let(::File)
        assumeTrue("ZENO_WAKE_REFERENCE_DIR not set", dir != null && dir.isDirectory)
        val clips = dir!!.listFiles { f -> f.name.endsWith(".wav") }.orEmpty().sortedBy { it.name }
        assertTrue("no recordings in $dir", clips.isNotEmpty())
        clips.forEach { clip ->
            val audio = readWav(clip)
            GAINS_DB.forEach { gain -> checkGate("${clip.name}, $gain dB", attenuate(audio, gain)) }
        }
    }

    @Test fun gateNeverDoesMoreWork() {
        val speech = readWav(File(resource("synth_wake").path + ".wav"))
        val clip = silence(2.0) + speech + roomNoise(3.0) + speech
        val plain = CountingModels(models)
        val gated = CountingModels(models)
        scoresOf(WakeWordPipeline(plain), clip)
        scoresOf(WakeWordPipeline(gated, WakeWordPipeline.SILENCE_DBFS), clip)
        assertTrue("mel ${gated.mel} vs ${plain.mel}", gated.mel <= plain.mel)
        assertTrue("embeddings ${gated.embeddings} vs ${plain.embeddings}", gated.embeddings <= plain.embeddings)
        assertTrue("scores ${gated.scores} vs ${plain.scores}", gated.scores < plain.scores)
    }

    // ---- Trigger ----

    @Test fun triggerFiresAtThreshold() {
        val trigger = WakeTrigger(threshold = 0.5f)
        assertFalse(trigger.offer(0.49f, 0))
        assertTrue(trigger.offer(0.5f, 80))
    }

    @Test fun triggerWaitsOutRefractory() {
        val trigger = WakeTrigger(threshold = 0.5f)
        assertTrue(trigger.offer(0.9f, 1000))
        assertFalse(trigger.offer(0.9f, 2499))
        assertTrue(trigger.offer(0.9f, 2500))
    }

    @Test fun triggerResetClearsRefractory() {
        val trigger = WakeTrigger(threshold = 0.5f)
        assertTrue(trigger.offer(0.9f, 1000))
        assertFalse(trigger.offer(0.9f, 1200))
        trigger.reset()
        assertTrue(trigger.offer(0.9f, 1200))
    }

    // ---- Helpers ----

    private data class Result(val peak: Float, val maxScoreDiff: Float, val maxEmbeddingDiff: Float)

    private fun compare(base: File): Result {
        val audio = readWav(File(base.path + ".wav"))
        val expectedScores = File(base.path + ".scores.txt").readLines().filter { it.isNotBlank() }.map { it.toFloat() }
        val expectedEmbeddings = readFloats(File(base.path + ".embeddings.bin"))
        val pipeline = WakeWordPipeline(models)
        val probe = RecordingModels(models)
        val probed = WakeWordPipeline(probe)

        val chunks = audio.size / WakeWordPipeline.CHUNK_SAMPLES
        assertEquals("${base.name}: chunk count", expectedScores.size, chunks)
        var maxScoreDiff = 0f
        var maxEmbeddingDiff = 0f
        var peak = 0f
        for (c in 0 until chunks) {
            val chunk = audio.copyOfRange(c * WakeWordPipeline.CHUNK_SAMPLES, (c + 1) * WakeWordPipeline.CHUNK_SAMPLES)
            val score = pipeline.process(chunk)
            probed.process(chunk)
            maxScoreDiff = maxOf(maxScoreDiff, abs(score - expectedScores[c]))
            peak = maxOf(peak, score)
        }
        // Each chunk's embedding is computed once, in order (the warm-up chunks' when the first score needs them).
        assertEquals("${base.name}: embeddings computed", chunks, probe.embeddings.size)
        probe.embeddings.forEachIndexed { c, embedding ->
            for (i in embedding.indices) {
                maxEmbeddingDiff = maxOf(maxEmbeddingDiff, abs(embedding[i] - expectedEmbeddings[c * WakeWordPipeline.EMBEDDING_SIZE + i]))
            }
        }
        println("${base.name}: $chunks chunks, peak $peak, max score diff $maxScoreDiff, max embedding diff $maxEmbeddingDiff")
        assertTrue("${base.name}: embeddings differ by $maxEmbeddingDiff", maxEmbeddingDiff < 1e-3f)
        assertTrue("${base.name}: scores differ by $maxScoreDiff", maxScoreDiff < 1e-3f)
        return Result(peak, maxScoreDiff, maxEmbeddingDiff)
    }

    /**
     * Runs [audio] through the pipeline with and without the silence gate. Every score the gated pipeline
     * computes must be bit-identical; every chunk it skips must have scored (ungated) far below any
     * wake threshold; and detections at every sensitivity must be the same.
     */
    private fun checkGate(name: String, audio: ShortArray, minSkipped: Double? = null) {
        val plain = WakeWordPipeline(models)
        val gated = WakeWordPipeline(models, WakeWordPipeline.SILENCE_DBFS)
        val plainScores = ArrayList<Float>()
        val gatedScores = ArrayList<Float>()
        var skipped = 0
        var worstSkipped = 0f
        val chunks = audio.size / WakeWordPipeline.CHUNK_SAMPLES
        for (c in 0 until chunks) {
            val chunk = audio.copyOfRange(c * WakeWordPipeline.CHUNK_SAMPLES, (c + 1) * WakeWordPipeline.CHUNK_SAMPLES)
            val a = plain.process(chunk)
            val b = gated.process(chunk)
            if (gated.lastScored) {
                assertEquals("$name: chunk $c", a.toRawBits(), b.toRawBits())
            } else {
                if (c >= WakeWordPipeline.WARMUP_PREDICTIONS) skipped++
                worstSkipped = maxOf(worstSkipped, a)
            }
            plainScores += a
            gatedScores += b
        }
        val skippedShare = skipped.toDouble() / chunks
        println("$name: skipped ${"%.0f".format(skippedShare * 100)}% of $chunks chunks, highest skipped score $worstSkipped")
        assertTrue("$name: skipped a chunk scoring $worstSkipped", worstSkipped < MAX_SKIPPED_SCORE)
        listOf(0.3f, 0.5f, 0.8f).forEach { threshold ->
            assertEquals("$name: detections at $threshold", detections(plainScores, threshold), detections(gatedScores, threshold))
        }
        if (minSkipped != null) assertTrue("$name: only skipped $skippedShare", skippedShare >= minSkipped)
    }

    /** Chunk indices where [WakeTrigger] fires, with chunks 80 ms apart. */
    private fun detections(scores: List<Float>, threshold: Float): List<Int> {
        val trigger = WakeTrigger(threshold)
        return scores.indices.filter { i -> trigger.offer(scores[i], i * 80L) }
    }

    private fun silence(seconds: Double) = ShortArray((seconds * WakeWordPipeline.SAMPLE_RATE).toInt())

    /** Steady hiss at about -80 dBFS, like a quiet bedroom through the phone mic. */
    private fun roomNoise(seconds: Double): ShortArray {
        val random = java.util.Random(7)
        return ShortArray((seconds * WakeWordPipeline.SAMPLE_RATE).toInt()) { Math.round(random.nextGaussian() * 3.3).toInt().toShort() }
    }

    /** Turns speech down by [db] (negative) to stand in for someone further away or speaking softly. */
    private fun attenuate(audio: ShortArray, db: Int): ShortArray {
        val gain = Math.pow(10.0, db / 20.0)
        return ShortArray(audio.size) { Math.round(audio[it] * gain).toInt().toShort() }
    }

    private class CountingModels(private val inner: WakeModels) : WakeModels by inner {
        var mel = 0
        var embeddings = 0
        var scores = 0

        override fun melspectrogram(samples: FloatArray, count: Int) = inner.melspectrogram(samples, count).also { mel++ }
        override fun embedding(window: FloatArray) = inner.embedding(window).also { embeddings++ }
        override fun score(features: FloatArray) = inner.score(features).also { scores++ }
        override fun close() = Unit
    }

    private fun scoresOf(pipeline: WakeWordPipeline, audio: ShortArray): List<Float> =
        (0 until audio.size / WakeWordPipeline.CHUNK_SAMPLES).map { c ->
            pipeline.process(audio.copyOfRange(c * WakeWordPipeline.CHUNK_SAMPLES, (c + 1) * WakeWordPipeline.CHUNK_SAMPLES))
        }

    /** Passes through to the real models, remembering every stream embedding (not the start-up noise ones). */
    private class RecordingModels(private val inner: WakeModels) : WakeModels by inner {
        val embeddings = ArrayList<FloatArray>()
        private var noiseLeft = inner.featureFrames

        override fun embedding(window: FloatArray): FloatArray = inner.embedding(window).also {
            if (noiseLeft > 0) noiseLeft-- else embeddings += it
        }

        override fun close() = Unit
    }

    private fun resource(name: String): File = File(FIXTURES, name)

    private fun readFloats(file: File): FloatArray {
        val buffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(buffer.remaining()).also { buffer.get(it) }
    }

    /** 16 kHz mono 16-bit PCM WAV samples. */
    private fun readWav(file: File): ShortArray {
        val bytes = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        while (pos + 8 <= bytes.limit()) {
            val id = String(ByteArray(4) { bytes.get(pos + it) }, Charsets.US_ASCII)
            val size = bytes.getInt(pos + 4)
            if (id == "fmt ") {
                assertEquals("PCM", 1, bytes.getShort(pos + 8).toInt())
                assertEquals("mono", 1, bytes.getShort(pos + 10).toInt())
                assertEquals("16 kHz", 16_000, bytes.getInt(pos + 12))
                assertEquals("16-bit", 16, bytes.getShort(pos + 22).toInt())
            }
            if (id == "data") {
                val n = minOf(size, bytes.limit() - pos - 8) / 2
                return ShortArray(n) { bytes.getShort(pos + 8 + it * 2) }
            }
            pos += 8 + size + (size and 1)
        }
        error("No data chunk in $file")
    }

    companion object {
        private val ASSETS = File("src/main/assets/wakeword")
        private val FIXTURES = File("src/test/resources/wakeword")
        /** Down to 40 dB quieter than the recordings: a soft voice across the room. */
        private val GAINS_DB = listOf(0, -10, -20, -30, -40)
        /** A skipped chunk must have scored below this ungated: a tenth of the Relaxed threshold. */
        private const val MAX_SKIPPED_SCORE = 0.03f
        private lateinit var models: OnnxWakeModels

        @BeforeClass @JvmStatic fun load() {
            models = OnnxWakeModels(
                File(ASSETS, "melspectrogram.onnx").readBytes(),
                File(ASSETS, "embedding_model.onnx").readBytes(),
                File(ASSETS, "zeno.onnx").readBytes(),
            )
        }

        @AfterClass @JvmStatic fun close() = models.close()
    }
}
