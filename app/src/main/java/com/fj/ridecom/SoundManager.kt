package com.fj.ridecom

import android.media.AudioManager
import android.media.ToneGenerator

class SoundManager {
    private val toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
    
    private var lastWeakSignalTime = 0L
    private val weakSignalCooldown = 15000L // 15 seconds cooldown
    
    @Volatile
    private var released = false

    private fun playTone(toneType: Int, durationMs: Int) {
        if (!released) {
            try {
                toneGenerator.startTone(toneType, durationMs)
            } catch (e: Exception) {
                // Ignore if already released or other errors
            }
        }
    }

    fun playConnected() {
        playTone(ToneGenerator.TONE_PROP_PROMPT, 200)
    }

    fun playDisconnected() {
        playTone(ToneGenerator.TONE_PROP_BEEP2, 300)
    }

    fun playReconnected() {
        playTone(ToneGenerator.TONE_PROP_ACK, 200)
    }

    fun playReconnecting() {
        Thread {
            repeat(3) {
                if (!released) {
                    playTone(ToneGenerator.TONE_CDMA_SOFT_ERROR_LITE, 150)
                    try { Thread.sleep(400) } catch (_: Exception) {}
                }
            }
        }.start()
    }

    fun playWeakSignal() {
        val now = System.currentTimeMillis()
        if (now - lastWeakSignalTime > weakSignalCooldown) {
            playTone(ToneGenerator.TONE_CDMA_SOFT_ERROR_LITE, 200)
            lastWeakSignalTime = now
        }
    }

    fun playMuteChanged(isMuted: Boolean) {
        if (isMuted) {
            playTone(ToneGenerator.TONE_CDMA_ABBR_ALERT, 100)
        } else {
            playTone(ToneGenerator.TONE_CDMA_PIP, 100)
        }
    }

    fun release() {
        released = true
        try {
            toneGenerator.release()
        } catch (e: Exception) {
            // Ignore
        }
    }
}
