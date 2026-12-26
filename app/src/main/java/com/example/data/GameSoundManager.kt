package com.example.data

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.example.R

enum class GameSound {
    TAP,
    TOGGLE,
    KICKOFF,
    BACK,
    YES,
    NO,
    REVEAL,
    HINT,
    WIN,
    LOSS
}

/**
 * Low-latency SoundPool player backed by real CC0 Kenney studio game audio assets
 * bundled in res/raw/.
 */
class GameSoundManager(context: Context) {

    private val prefs = context.getSharedPreferences("pitchguess_audio", Context.MODE_PRIVATE)

    @Volatile
    var isMuted: Boolean = prefs.getBoolean(KEY_MUTED, false)
        private set

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val soundIds: Map<GameSound, Int> = mapOf(
        GameSound.TAP to soundPool.load(context, R.raw.sfx_tap, 1),
        GameSound.TOGGLE to soundPool.load(context, R.raw.sfx_toggle, 1),
        GameSound.KICKOFF to soundPool.load(context, R.raw.sfx_kickoff, 1),
        GameSound.BACK to soundPool.load(context, R.raw.sfx_back, 1),
        GameSound.YES to soundPool.load(context, R.raw.sfx_yes, 1),
        GameSound.NO to soundPool.load(context, R.raw.sfx_no, 1),
        GameSound.REVEAL to soundPool.load(context, R.raw.sfx_reveal, 1),
        GameSound.HINT to soundPool.load(context, R.raw.sfx_hint, 1),
        GameSound.WIN to soundPool.load(context, R.raw.sfx_win, 1),
        GameSound.LOSS to soundPool.load(context, R.raw.sfx_loss, 1)
    )

    fun toggleMute(): Boolean {
        isMuted = !isMuted
        prefs.edit().putBoolean(KEY_MUTED, isMuted).apply()
        if (!isMuted) play(GameSound.TOGGLE)
        return isMuted
    }

    fun play(sound: GameSound, volume: Float = 0.85f) {
        if (isMuted) return
        val id = soundIds[sound] ?: return
        if (id != 0) {
            val rate = if (sound == GameSound.REVEAL) 1.04f else 1.0f
            soundPool.play(id, volume, volume, 1, 0, rate)
        }
    }

    fun release() {
        soundPool.release()
    }

    private companion object {
        const val KEY_MUTED = "sound_muted"
    }
}
