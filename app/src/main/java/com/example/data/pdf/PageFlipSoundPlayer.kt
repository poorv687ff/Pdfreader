package com.example.data.pdf

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Plays 4 distinct realistic page-flip sounds offline via [AudioTrack]:
 *  1. Main sound extracted from the user's reference video (`R.raw.page_flip_main`) — plays ~62% of the time!
 *  2. Classic dry paper flip (original synthesized sound) — ~13%
 *  3. Crisp soft thin-page flick (new synthesized sound) — ~13%
 *  4. Thick warm book-leaf turn (new synthesized sound) — ~12%
 */
class PageFlipSoundPlayer(context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val defaultSampleRate = 22050
    private val picker = Random(System.currentTimeMillis())

    private val mainVideoClip: Pair<Int, ShortArray>? = loadWavFromRaw(context, R.raw.page_flip_main)

    private val pcmClassicFwd: ShortArray = synthesizeClassicFlip(pitchFactor = 1.0f, seed = 42)
    private val pcmClassicBwd: ShortArray = synthesizeClassicFlip(pitchFactor = 0.88f, seed = 99)

    private val pcmCrispSoftFwd: ShortArray = synthesizeCrispSoftFlip(pitchFactor = 1.18f, seed = 131)
    private val pcmCrispSoftBwd: ShortArray = synthesizeCrispSoftFlip(pitchFactor = 1.04f, seed = 173)

    private val pcmThickPageFwd: ShortArray = synthesizeThickPageFlip(pitchFactor = 0.90f, seed = 211)
    private val pcmThickPageBwd: ShortArray = synthesizeThickPageFlip(pitchFactor = 0.78f, seed = 257)

    fun playFlip(forward: Boolean = true) {
        scope.launch {
            runCatching {
                val roll = picker.nextInt(100)
                val (sampleRate, samples, playbackRateFactor) = when {
                    // Main video sound plays MORE often than the other 3 combined (62%)!
                    roll < 62 && mainVideoClip != null -> {
                        val slightVar = if (forward) {
                            0.97f + picker.nextFloat() * 0.06f
                        } else {
                            0.90f + picker.nextFloat() * 0.05f
                        }
                        Triple(mainVideoClip.first, mainVideoClip.second, slightVar)
                    }
                    roll < 75 -> Triple(defaultSampleRate, if (forward) pcmClassicFwd else pcmClassicBwd, 1.0f)
                    roll < 88 -> Triple(defaultSampleRate, if (forward) pcmCrispSoftFwd else pcmCrispSoftBwd, 1.0f)
                    else -> Triple(defaultSampleRate, if (forward) pcmThickPageFwd else pcmThickPageBwd, 1.0f)
                }

                val effectiveRate = (sampleRate * playbackRateFactor).toInt().coerceIn(11025, 48000)
                val bufferBytes = samples.size * 2
                val minBuf = AudioTrack.getMinBufferSize(
                    effectiveRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(bufferBytes)

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(effectiveRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(samples, 0, samples.size)
                track.play()
                Thread.sleep((samples.size * 1000L / effectiveRate) + 80L)
                track.stop()
                track.release()
            }
        }
    }

    private fun loadWavFromRaw(context: Context, resId: Int): Pair<Int, ShortArray>? = runCatching {
        val bytes = context.resources.openRawResource(resId).use { it.readBytes() }
        if (bytes.size < 44) return@runCatching null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        // Verify RIFF/WAVE header
        if (bytes[0] != 'R'.code.toByte() || bytes[1] != 'I'.code.toByte() ||
            bytes[2] != 'F'.code.toByte() || bytes[3] != 'F'.code.toByte()
        ) return@runCatching null

        var sampleRate = defaultSampleRate
        var dataOffset = -1
        var dataSize = 0
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(pos + 4)
            if (id == "fmt " && pos + 20 <= bytes.size) {
                sampleRate = buf.getInt(pos + 12)
            } else if (id == "data") {
                dataOffset = pos + 8
                dataSize = chunkSize.coerceAtMost(bytes.size - dataOffset)
                break
            }
            if (chunkSize < 0) break
            pos += 8 + chunkSize + (chunkSize and 1)
        }
        if (dataOffset < 0 || dataSize <= 0) return@runCatching null

        val sampleCount = dataSize / 2
        val shorts = ShortArray(sampleCount)
        buf.position(dataOffset)
        buf.asShortBuffer().get(shorts)
        sampleRate to shorts
    }.getOrNull()

    /** Original dry paper-flip sound (kept intact). */
    private fun synthesizeClassicFlip(pitchFactor: Float, seed: Int): ShortArray {
        val durationSec = 0.24f
        val count = (defaultSampleRate * durationSec).toInt()
        val out = ShortArray(count)
        val rng = Random(seed)

        var lp1 = 0f
        var lp2 = 0f
        var prevRaw = 0f

        for (i in 0 until count) {
            val t = i.toFloat() / count.toFloat()
            val white = rng.nextFloat() * 2f - 1f
            val hp = white - prevRaw * 0.78f
            prevRaw = white

            val cutoff = (0.14f + 0.42f * sin(t * PI).toFloat()) * pitchFactor
            lp1 += cutoff.coerceIn(0.05f, 0.85f) * (hp - lp1)
            lp2 += (cutoff * 0.8f).coerceIn(0.05f, 0.75f) * (lp1 - lp2)

            val liftEnv = sin(t.coerceIn(0f, 1f) * PI).toFloat()
            val whooshEnv = exp(-((t - 0.56f) * (t - 0.56f)) / 0.035f)
            val flutter = 0.85f + 0.15f * sin(t * 28f * PI).toFloat()
            val env = (0.28f * liftEnv + 0.72f * whooshEnv) * flutter

            val sample = (lp2 * env * 1.9f).coerceIn(-1f, 1f)
            out[i] = (sample * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    /** Sound #2 (new): crisp light thin-paper double flick. */
    private fun synthesizeCrispSoftFlip(pitchFactor: Float, seed: Int): ShortArray {
        val durationSec = 0.19f
        val count = (defaultSampleRate * durationSec).toInt()
        val out = ShortArray(count)
        val rng = Random(seed)

        var lp = 0f
        var prevRaw = 0f
        for (i in 0 until count) {
            val t = i.toFloat() / count.toFloat()
            val white = rng.nextFloat() * 2f - 1f
            // Stronger high-pass for airy, crisp thin-sheet texture
            val hp = white - prevRaw * 0.90f
            prevRaw = white

            val cutoff = (0.24f + 0.48f * sin(t * PI).toFloat()) * pitchFactor
            lp += cutoff.coerceIn(0.08f, 0.92f) * (hp - lp)

            val flick1 = exp(-((t - 0.24f) * (t - 0.24f)) / 0.012f)
            val flick2 = exp(-((t - 0.62f) * (t - 0.62f)) / 0.022f)
            val env = (0.68f * flick1 + 0.82f * flick2) * (0.9f + 0.1f * sin(t * 42f * PI).toFloat())

            val sample = (lp * env * 1.65f).coerceIn(-1f, 1f)
            out[i] = (sample * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    /** Sound #3 (new): warm, heavier thick book-page turn with soft settle thump. */
    private fun synthesizeThickPageFlip(pitchFactor: Float, seed: Int): ShortArray {
        val durationSec = 0.31f
        val count = (defaultSampleRate * durationSec).toInt()
        val out = ShortArray(count)
        val rng = Random(seed)

        var lp1 = 0f
        var lp2 = 0f
        var prevRaw = 0f
        for (i in 0 until count) {
            val t = i.toFloat() / count.toFloat()
            val white = rng.nextFloat() * 2f - 1f
            val hp = white - prevRaw * 0.52f
            prevRaw = white

            val sweep = (0.09f + 0.26f * sin(t * PI).toFloat()) * pitchFactor
            lp1 += sweep.coerceIn(0.04f, 0.65f) * (hp - lp1)
            lp2 += (sweep * 0.68f).coerceIn(0.04f, 0.55f) * (lp1 - lp2)

            val slideEnv = sin(t * PI).toFloat() * 0.45f
            val swooshEnv = exp(-((t - 0.50f) * (t - 0.50f)) / 0.055f)
            val settleThump = exp(-((t - 0.82f) * (t - 0.82f)) / 0.008f) * 0.55f *
                sin((t - 0.80f) * 140f * PI).toFloat()

            val sample = ((lp2 * (slideEnv + swooshEnv) * 2.1f) + settleThump * 0.22f).coerceIn(-1f, 1f)
            out[i] = (sample * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }
}
