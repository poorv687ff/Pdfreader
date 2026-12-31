package com.example.data.pdf

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.util.Log
import com.example.R

private const val TAG = "PageFlipSound"

/**
 * Plays the single authentic page-flip sound extracted from the user's video
 * (`R.raw.page_flip_main`) using Android's low-latency [SoundPool] on [AudioAttributes.USAGE_MEDIA]
 * so it is reliably audible on all phones (not silenced with system/touch sounds!).
 */
class PageFlipSoundPlayer(private val context: Context) {

    private var soundId: Int = 0
    @Volatile
    private var isLoaded: Boolean = false

    private val soundPool: SoundPool? = runCatching {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(attrs)
            .build()
            .apply {
                setOnLoadCompleteListener { _, sampleId, status ->
                    if (status == 0 && sampleId == soundId) {
                        isLoaded = true
                    } else {
                        Log.w(TAG, "SoundPool load failed: status=$status sampleId=$sampleId")
                    }
                }
                soundId = load(context, R.raw.page_flip_main, 1)
            }
    }.onFailure {
        Log.e(TAG, "Failed to initialize SoundPool", it)
    }.getOrNull()

    fun playFlip(forward: Boolean = true) {
        val rate = if (forward) 1.0f else 0.94f
        val pool = soundPool
        if (pool != null && isLoaded && soundId != 0) {
            val streamId = pool.play(soundId, 1.0f, 1.0f, 1, 0, rate)
            if (streamId != 0) return
        }

        // Reliable MediaPlayer fallback if SoundPool is still loading or unavailable on an OEM device.
        runCatching {
            val mp = MediaPlayer.create(
                context,
                R.raw.page_flip_main,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
                0
            )
            mp?.setVolume(1.0f, 1.0f)
            mp?.setOnCompletionListener { player ->
                runCatching { player.release() }
            }
            mp?.setOnErrorListener { player, _, _ ->
                runCatching { player.release() }
                true
            }
            mp?.start()
        }.onFailure {
            Log.e(TAG, "MediaPlayer fallback failed", it)
        }
    }

    fun release() {
        runCatching { soundPool?.release() }
    }
}
