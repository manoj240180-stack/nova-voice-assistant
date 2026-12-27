package com.example.nova

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.widget.Toast
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.SpeechService
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale
import org.vosk.android.RecognitionListener as VoskListener

class JarvisService : Service(), TextToSpeech.OnInitListener {

    companion object {
        // Nova only listens for these words. Say any one of them to wake it.
        val WAKE_WORDS = listOf("nova", "computer", "jarvis")

        // True while the service is running (the app screen reads this)
        @Volatile var running = false
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var tts: TextToSpeech
    private var ttsReady = false

    private var model: Model? = null
    private var wakeRecognizer: Recognizer? = null
    private var wakeService: SpeechService? = null
    private var recognizer: SpeechRecognizer? = null
    private var busy = false
    private var retries = 0          // how many times we may listen again after silence
    private var shownVoice = ""
    private var speakToken = 0
    private var pendingThen: String? = null

    private var lastHeard = ""
    private var lastShown = 0L

    private val memory by lazy { Memory(this) }

    private val brain by lazy {
        Brain(
            memory.apiKey.ifBlank { Secrets.GEMINI_KEY },
            Actions(NovaAccessibilityService.instance ?: this),
            memory
        )
    }

    private fun isTamil() = memory.language == "ta"

    override fun onCreate() {
        super.onCreate()
        running = true
        NovaState.update(mode = NovaMode.ASLEEP)
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notification)
        }
        tts = TextToSpeech(this, this)
        loadModel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onInit(status: Int) {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { next(utteranceId) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { next(utteranceId) }
        })
        ttsReady = true
    }

    // After Nova finishes speaking: either listen for a command or go back to waiting
    private fun next(id: String?) {
        main.post {
            pendingThen = null
            // a short pause so the microphone does not pick up the end of Nova's own voice
            if (id == "listen") main.postDelayed({ listen() }, 350) else startWake()
        }
    }

    // ---------- Voice: language, voice choice, speed ----------

    private fun applyVoice() {
        val lang = if (isTamil()) Locale("ta", "IN") else Locale("en", "IN")
        val r = tts.setLanguage(lang)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            Toast.makeText(
                this,
                "Voice for this language is not installed. Using English.",
                Toast.LENGTH_LONG
            ).show()
            tts.setLanguage(Locale("en", "IN"))
            return
        }
        try {
            val installed = tts.voices
                ?.filter { it.locale.language == lang.language && it.features?.contains("notInstalled") != true }
                ?.sortedBy { it.name }
                ?: emptyList()
            val chosen = if (memory.voiceIndex >= 0 && installed.isNotEmpty())
                installed[memory.voiceIndex % installed.size]
            else
                installed.sortedWith(
                    compareBy<Voice>({ it.locale.country == lang.country }, { it.quality })
                ).lastOrNull()
            if (chosen != null) {
                tts.voice = chosen
                if (chosen.name != shownVoice) {
                    shownVoice = chosen.name
                    Toast.makeText(this, "Nova voice: ${chosen.name}", Toast.LENGTH_LONG).show()
                }
            }
        } catch (e: Exception) {
            // keep the default voice
        }
        tts.setSpeechRate(memory.speechRate)
    }

    private fun speak(text: String, then: String) {
        if (!ttsReady) { next(then); return }
        NovaState.update(mode = NovaMode.SPEAKING)
        applyVoice()
        val token = ++speakToken
        pendingThen = then
        val result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, then)
        if (result != TextToSpeech.SUCCESS) { next(then); return }
        // safety net: if the voice engine never says "done", carry on anyway
        main.postDelayed({
            if (token == speakToken && pendingThen != null) next(then)
        }, 20000L + text.length * 80L)
    }

    // ---------- Model loading ----------

    private fun loadModel() {
        Thread {
            try {
                val target = File(filesDir, "vosk-model")
                if (!File(target, "conf/model.conf").exists()) {
                    target.deleteRecursively()
                    copyAssetFolder("model-en-us", target)
                }
                val m = Model(target.absolutePath)
                model = m
                main.post {
                    Toast.makeText(this, "Nova model loaded", Toast.LENGTH_LONG).show()
                    speak(if (isTamil()) "நோவா தயார்." else "Nova is ready.", "wake")
                }
            } catch (e: Exception) {
                e.printStackTrace()
                main.post {
                    Toast.makeText(this, "Model error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun copyAssetFolder(assetPath: String, dest: File) {
        val items = assets.list(assetPath) ?: return
        if (items.isEmpty()) {
            try {
                dest.parentFile?.mkdirs()
                assets.open(assetPath).use { input ->
                    dest.outputStream().use { out -> input.copyTo(out) }
                }
            } catch (e: FileNotFoundException) {
                dest.mkdirs()
            }
        } else {
            dest.mkdirs()
            for (item in items) {
                copyAssetFolder("$assetPath/$item", File(dest, item))
            }
        }
    }

    // ---------- Wake word (Vosk, offline, limited to a few words) ----------

    private fun startWake() {
        val m = model ?: return
        stopWake()
        NovaState.update(mode = NovaMode.STANDBY)
        try {
            val words = WAKE_WORDS.joinToString(",") { "\"$it\"" }
            val grammar = "[$words,\"[unk]\"]"
            val rec = Recognizer(m, 16000.0f, grammar)
            wakeRecognizer = rec
            busy = false
            wakeService = SpeechService(rec, 16000.0f).also { svc ->
                svc.startListening(object : VoskListener {
                    override fun onPartialResult(hypothesis: String?) { check(hypothesis) }
                    override fun onResult(hypothesis: String?) { check(hypothesis) }
                    override fun onFinalResult(hypothesis: String?) {}
                    override fun onError(exception: Exception?) {
                        android.util.Log.e("NovaWake", "wake word error", exception)
                        main.postDelayed({ startWake() }, 1500)
                    }
                    override fun onTimeout() {}
                })
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun check(hypothesis: String?) {
        if (hypothesis == null) return
        val json = JSONObject(hypothesis)
        val heard = json.optString("partial").ifEmpty { json.optString("text") }
        if (heard.isEmpty()) return
        showHeard(heard)
        val words = heard.lowercase(Locale.ROOT).split(" ")
        if (!busy && words.any { it in WAKE_WORDS }) {
            busy = true
            main.post { onWake() }
        }
    }

    // Shows what Nova hears inside the notification (for testing), at most twice a second
    private fun showHeard(text: String) {
        val now = System.currentTimeMillis()
        if (text == lastHeard || now - lastShown < 500) return
        lastHeard = text
        lastShown = now
        val n = Notification.Builder(this, "nova")
            .setContentTitle("Nova is listening")
            .setContentText("Heard: $text")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        getSystemService(NotificationManager::class.java).notify(1, n)
    }

    private fun stopWake() {
        try { wakeService?.stop() } catch (e: Exception) {}
        try { wakeService?.shutdown() } catch (e: Exception) {}
        try { wakeRecognizer?.close() } catch (e: Exception) {}
        wakeService = null
        wakeRecognizer = null
    }

    private fun onWake() {
        stopWake()                 // free the microphone
        retries = 1                // if you stay silent, Nova listens one more time
        speak(if (isTamil()) "சொல்லுங்கள்?" else "Yes?", "listen")
    }

    // ---------- Listening for the command (Google speech, tuned for accuracy) ----------

    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speak("Speech recognition is not available.", "wake")
            return
        }
        NovaState.update(mode = NovaMode.LISTENING)
        val lang = if (isTamil()) "ta-IN" else "en-IN"
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : android.speech.RecognitionListener {
                override fun onResults(results: Bundle) {
                    val list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val scores = results.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                    var best = list?.firstOrNull()
                    if (list != null && scores != null && list.isNotEmpty() && scores.size == list.size) {
                        var bi = 0
                        for (i in list.indices) if (scores[i] > scores[bi]) bi = i
                        // keep the first result unless another one is clearly more confident
                        if (scores[bi] > scores[0] + 0.15f) best = list[bi]
                    }
                    if (best != null) handleCommand(best) else startWakeLater()
                }

                override fun onError(error: Int) {
                    val retryable = error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                    if (retryable && retries > 0) {
                        retries--
                        main.postDelayed({ listen() }, 400)
                    } else {
                        startWakeLater()
                    }
                }

                // the interface's voice bars follow your voice loudness
                override fun onRmsChanged(rmsdB: Float) {
                    NovaState.level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                }

                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                // wait a little longer before deciding that you have finished speaking
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                if (Build.VERSION.SDK_INT >= 33) {
                    // hint words so the recognizer picks them more often
                    putStringArrayListExtra(
                        RecognizerIntent.EXTRA_BIASING_STRINGS,
                        arrayListOf(
                            "Nova", "YouTube", "WhatsApp", "Instagram", "Bluetooth", "Wi-Fi",
                            "mobile data", "hotspot", "airplane mode", "flashlight", "alarm",
                            "timer", "reminder", "Tamil Nadu", "Chennai", "scroll down",
                            "scroll up", "close all apps", "quick settings", "do not disturb"
                        )
                    )
                }
            })
        }
    }

    private fun startWakeLater() {
        main.postDelayed({ recognizer?.destroy(); recognizer = null; startWake() }, 800)
    }

    private fun handleCommand(text: String) {
        NovaState.update(mode = NovaMode.THINKING, heard = text)
        Thread {
            val reply = try {
                brain.ask(text)
            } catch (e: Exception) {
                "Sorry, something went wrong."
            }
            val keepListening = brain.lastWasAi
            main.post {
                recognizer?.destroy()
                recognizer = null
                retries = 0   // no second try in follow-up mode
                NovaState.update(reply = reply)
                // "listen" means: after speaking, listen again without the wake word
                speak(reply, if (keepListening) "listen" else "wake")
            }
        }.start()
    }

    // ---------- Notification and cleanup ----------

    private fun buildNotification(): Notification {
        val channelId = "nova"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channelId, "Nova", NotificationManager.IMPORTANCE_LOW)
        )
        return Notification.Builder(this, channelId)
            .setContentTitle("Nova is listening")
            .setContentText("Say \"Nova\" or \"computer\", then your command")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
    }

    override fun onDestroy() {
        running = false
        NovaState.update(mode = NovaMode.ASLEEP)
        stopWake()
        recognizer?.destroy()
        try { model?.close() } catch (e: Exception) {}
        tts.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}