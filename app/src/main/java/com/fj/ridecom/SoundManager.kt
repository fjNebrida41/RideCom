package com.fj.ridecom

import android.media.AudioManager
import android.media.ToneGenerator

class SoundManager {
    private val toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
    
    private var lastWeakSignalTime = 0L
    private val weakSignalCooldown = 15000L // 15 seconds cooldown

    fun playConnected() {
        toneGenerator.startTone(ToneGenerator.TONE_PROP_PROMPT, 200)
    }

    fun playDisconnected() {
        toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
    }

    fun playReconnected() {
        toneGenerator.startTone(ToneGenerator.TONE_PROP_ACK, 200)
    }

    fun playWeakSignal() {
        val now = System.currentTimeMillis()
        if (now - lastWeakSignalTime > weakSignalCooldown) {
            toneGenerator.startTone(ToneGenerator.TONE_CDMA_SOFT_ERROR_LITE, 200)
            lastWeakSignalTime = now
        }
    }

    fun playMuteChanged(isMuted: Boolean) {
        if (isMuted) {
            toneGenerator.startTone(ToneGenerator.TONE_CDMA_ABBR_ALERT, 100)
        } else {
            toneGenerator.startTone(ToneGenerator.TONE_CDMA_PIP, 100)
        }
    }

    fun release() {
        toneGenerator.release()
    }
}
