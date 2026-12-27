package com.maya.ai.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import com.maya.ai.data.PrefsManager
import java.util.Locale

class VoiceManager(
    context: Context,
    private val prefs: PrefsManager,
    private val onReady: (List<Voice>) -> Unit
) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    var availableVoices: List<Voice> = emptyList()
        private set

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            availableVoices = tts?.voices
                ?.filter { it.locale.language == "hi" || it.locale.language == "en" }
                ?.sortedBy { it.name }
                ?: emptyList()
            applySavedVoice()
            onReady(availableVoices)
        }
    }

    fun applySavedVoice() {
        val engine = tts ?: return
        val locale = if (prefs.language == "English") Locale("en", "IN") else Locale("hi", "IN")
        val targetVoice = availableVoices.firstOrNull { it.name == prefs.selectedVoiceName }
            ?: availableVoices.firstOrNull {
                it.locale.language == locale.language && !it.isNetworkConnectionRequired
            }
            ?: availableVoices.firstOrNull { it.locale.language == locale.language }
        if (targetVoice != null) {
            engine.voice = targetVoice
        } else {
            val result = engine.setLanguage(locale)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.language = Locale.ENGLISH
            }
        }
        engine.setPitch(prefs.voicePitch)
        engine.setSpeechRate(prefs.voiceSpeed)
    }

    fun speak(text: String) {
        applySavedVoice()
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "maya_utt_${System.currentTimeMillis()}")
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
