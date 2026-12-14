package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.domain.IndonesianVoiceNumberParser
import com.example.domain.WeighingCalculator
import java.util.Locale
import java.util.UUID

enum class VoicePhase {
    IDLE,
    LISTENING,
    SPEAKING
}

data class VoiceApplyOutcome(
    val filledNumbers: List<Double>,
    val isGridFull: Boolean,
    val summaryMessage: String
)

/**
 * Hands-free continuous Indonesian voice weighing controller:
 * - Stays active non-stop in a SpeechRecognizer <-> TextToSpeech turn-taking loop
 * - Speaks back recognized numbers + "lanjutkan" while pausing mic to avoid self-echo
 * - Plays crisp confirmation beep & supports voice commands ("hapus"/"ulang", "kosongkan", "selesai"/"stop")
 * - Silently recovers from warehouse silence timeouts without stopping voice mode
 */
class ContinuousVoiceController(
    private val context: Context,
    private val onApplyNumbers: (List<Double>) -> VoiceApplyOutcome,
    private val onUndoLast: () -> Boolean,
    private val onClearFocused: () -> Unit,
    private val onHapticTick: () -> Unit
) {
    var isVoiceModeActive by mutableStateOf(false)
        private set

    var voicePhase by mutableStateOf(VoicePhase.IDLE)
        private set

    var rmsLevel by mutableFloatStateOf(0f)
        private set

    var feedbackText by mutableStateOf<String?>(null)
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var toneGenerator: ToneGenerator? = null
    private var isDestroyed = false
    private var pendingRestartRunnable: Runnable? = null
    private var ttsFallbackRunnable: Runnable? = null
    private var busyRetryCount = 0

    init {
        initTts()
        initTone()
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS && !isDestroyed) {
                    val idLocale = Locale.forLanguageTag("id-ID")
                    val res = tts?.setLanguage(idLocale)
                    ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
                    tts?.setSpeechRate(1.18f)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            mainHandler.post { onTtsFinished() }
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            mainHandler.post { onTtsFinished() }
                        }
                    })
                }
            }
        } catch (_: Exception) {
            ttsReady = false
        }
    }

    private fun initTone() {
        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
        } catch (_: Exception) {
            toneGenerator = null
        }
    }

    fun startNonStop() {
        if (isDestroyed) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            feedbackText = "Layanan pengenalan suara belum tersedia di perangkat ini."
            return
        }
        isVoiceModeActive = true
        busyRetryCount = 0
        playTone(ToneGenerator.TONE_PROP_BEEP)
        feedbackText = "Mode Suara Non-Stop AKTIF • Sebutkan angka berat, 'hapus', atau 'selesai'"
        scheduleListening(180L)
    }

    fun stopNonStop(spokenFarewell: Boolean = false) {
        isVoiceModeActive = false
        cancelPendingCallbacks()
        rmsLevel = 0f
        voicePhase = VoicePhase.IDLE
        stopRecognizerQuietly()
        if (spokenFarewell && ttsReady) {
            speakOnly("Suara selesai")
        } else {
            try {
                tts?.stop()
            } catch (_: Exception) {
            }
        }
        feedbackText = "Mode suara non-stop dimatikan."
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        if (isDestroyed) return null
        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(recognitionListener)
            }
        }
        return speechRecognizer
    }

    private fun recreateRecognizer() {
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    private fun stopRecognizerQuietly() {
        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    private fun scheduleListening(delayMs: Long) {
        cancelPendingRestart()
        if (!isVoiceModeActive || isDestroyed) return
        val r = Runnable {
            if (!isVoiceModeActive || isDestroyed) return@Runnable
            startListeningInternal()
        }
        pendingRestartRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun startListeningInternal() {
        if (!isVoiceModeActive || isDestroyed) return
        val rec = ensureRecognizer() ?: return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "id-ID")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
        }
        try {
            voicePhase = VoicePhase.LISTENING
            rec.startListening(intent)
        } catch (_: Exception) {
            recreateRecognizer()
            scheduleListening(500L)
        }
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (!isVoiceModeActive) return
            busyRetryCount = 0
            voicePhase = VoicePhase.LISTENING
        }

        override fun onBeginningOfSpeech() {}

        override fun onRmsChanged(rmsdB: Float) {
            if (!isVoiceModeActive || voicePhase != VoicePhase.LISTENING) {
                rmsLevel = 0f
                return
            }
            // Normalize typical Android mic rmsdB (-2..10) into 0f..1f
            rmsLevel = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f)
        }

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
            rmsLevel = 0f
        }

        override fun onError(error: Int) {
            rmsLevel = 0f
            if (!isVoiceModeActive || isDestroyed) {
                voicePhase = VoicePhase.IDLE
                return
            }
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
                SpeechRecognizer.ERROR_AUDIO -> {
                    isVoiceModeActive = false
                    voicePhase = VoicePhase.IDLE
                    feedbackText = "Mikrofon bermasalah atau izin ditolak (kode $error)."
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    busyRetryCount++
                    recreateRecognizer()
                    scheduleListening((450L * busyRetryCount.coerceAtMost(3)))
                }
                else -> {
                    // Normal silence timeout / no match in warehouse — seamlessly keep listening!
                    voicePhase = VoicePhase.LISTENING
                    scheduleListening(300L)
                }
            }
        }

        override fun onResults(results: Bundle?) {
            rmsLevel = 0f
            if (!isVoiceModeActive || isDestroyed) return
            val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty().trim()
            if (spoken.isBlank()) {
                scheduleListening(280L)
                return
            }
            handleTranscript(spoken)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!isVoiceModeActive || voicePhase != VoicePhase.LISTENING) return
            val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!partial.isNullOrBlank()) {
                feedbackText = "Mendengar: \"$partial\""
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun handleTranscript(transcript: String) {
        val lower = transcript.lowercase(Locale.forLanguageTag("id-ID")).trim()

        // 1. Voice stop command
        if (lower == "selesai" || lower == "stop" || lower == "berhenti" || lower == "matikan suara" || lower.endsWith(" selesai")) {
            playTone(ToneGenerator.TONE_PROP_NACK)
            onHapticTick()
            stopNonStop(spokenFarewell = true)
            return
        }

        // 2. Voice undo command
        if (lower == "hapus" || lower == "ulang" || lower == "batal" || lower == "hapus terakhir") {
            val undone = onUndoLast()
            playTone(ToneGenerator.TONE_PROP_BEEP2)
            onHapticTick()
            if (undone) {
                feedbackText = "Input terakhir dihapus • Menunggu angka berikutnya..."
                speakThenResume("Dihapus, lanjutkan")
            } else {
                feedbackText = "Tidak ada input suara untuk dihapus."
                speakThenResume("Lanjutkan")
            }
            return
        }

        // 3. Voice clear active cell command
        if (lower == "kosongkan" || lower == "hapus kotak") {
            onClearFocused()
            playTone(ToneGenerator.TONE_PROP_BEEP2)
            onHapticTick()
            feedbackText = "Kotak aktif dikosongkan."
            speakThenResume("Dikosongkan, lanjutkan")
            return
        }

        // 4. Parse numbers (single or multiple in one breath)
        val numbers = IndonesianVoiceNumberParser.parseSequence(transcript)
        if (numbers.isEmpty()) {
            feedbackText = "Belum terbaca angka dari \"$transcript\" • Tetap mendengarkan..."
            scheduleListening(350L)
            return
        }

        val outcome = onApplyNumbers(numbers)
        if (outcome.filledNumbers.isEmpty()) {
            feedbackText = outcome.summaryMessage
            if (outcome.isGridFull) {
                playTone(ToneGenerator.TONE_PROP_BEEP2)
                isVoiceModeActive = false
                voicePhase = VoicePhase.IDLE
                speakOnly("Semua kotak sudah penuh")
            } else {
                scheduleListening(350L)
            }
            return
        }

        playTone(ToneGenerator.TONE_PROP_ACK)
        onHapticTick()
        feedbackText = outcome.summaryMessage

        if (outcome.isGridFull) {
            isVoiceModeActive = false
            voicePhase = VoicePhase.IDLE
            val speech = formatNumbersForIndonesianTts(outcome.filledNumbers) + ", semua kotak penuh"
            speakOnly(speech)
        } else {
            val speech = formatNumbersForIndonesianTts(outcome.filledNumbers) + ", lanjutkan"
            speakThenResume(speech)
        }
    }

    private fun formatNumbersForIndonesianTts(numbers: List<Double>): String {
        if (numbers.size > 4) {
            return "${numbers.size} angka masuk"
        }
        return numbers.joinToString(", ") { n ->
            val r = WeighingCalculator.round1(n)
            if (r % 1.0 == 0.0) {
                r.toInt().toString()
            } else {
                val whole = r.toInt()
                val dec = ((r - whole) * 10.0 + 0.001).toInt()
                "$whole koma $dec"
            }
        }
    }

    private fun speakThenResume(phrase: String) {
        if (!isVoiceModeActive || isDestroyed) return
        stopRecognizerQuietly()
        if (!ttsReady || tts == null) {
            scheduleListening(350L)
            return
        }
        voicePhase = VoicePhase.SPEAKING
        val uttId = "tg_${UUID.randomUUID().toString().take(8)}"
        cancelTtsFallback()
        // Safety fallback in case OEM TTS engine never invokes onDone
        val fallback = Runnable { onTtsFinished() }
        ttsFallbackRunnable = fallback
        mainHandler.postDelayed(fallback, 4500L)
        try {
            tts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, uttId)
        } catch (_: Exception) {
            onTtsFinished()
        }
    }

    private fun speakOnly(phrase: String) {
        if (!ttsReady || tts == null || isDestroyed) return
        try {
            tts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "tg_end")
        } catch (_: Exception) {
        }
    }

    private fun onTtsFinished() {
        cancelTtsFallback()
        if (!isVoiceModeActive || isDestroyed) {
            voicePhase = VoicePhase.IDLE
            return
        }
        // Short 240ms gap after speaker stops so mic never picks up echo
        scheduleListening(240L)
    }

    private fun playTone(toneType: Int) {
        try {
            toneGenerator?.startTone(toneType, 120)
        } catch (_: Exception) {
        }
    }

    private fun cancelPendingRestart() {
        pendingRestartRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRestartRunnable = null
    }

    private fun cancelTtsFallback() {
        ttsFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        ttsFallbackRunnable = null
    }

    private fun cancelPendingCallbacks() {
        cancelPendingRestart()
        cancelTtsFallback()
    }

    fun clearFeedback() {
        feedbackText = null
    }

    fun destroy() {
        isDestroyed = true
        isVoiceModeActive = false
        cancelPendingCallbacks()
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        try {
            toneGenerator?.release()
        } catch (_: Exception) {
        }
        toneGenerator = null
    }
}
