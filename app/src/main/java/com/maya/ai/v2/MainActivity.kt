package com.maya.ai.v2

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {

    private lateinit var speechRecognizer: SpeechRecognizer
    private lateinit var tts: TextToSpeech
    private val networkExecutor = Executors.newSingleThreadExecutor()

    private var statusText = mutableStateOf("Tap orb to speak")
    private var responseText = mutableStateOf("Hi, I am Maya AI")
    private var isListening = mutableStateOf(false)
    private var preferredSpeechLocale by mutableStateOf(Locale("en", "IN"))
    private var isTtsReady = false

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                startListening()
            } else {
                statusText.value = "Mic permission denied"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        tts = TextToSpeech(this, this)
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening.value = true
                statusText.value = "Listening..."
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                isListening.value = false
                statusText.value = "Processing..."
            }

            override fun onError(error: Int) {
                isListening.value = false
                statusText.value = "Tap orb to speak"
                responseText.value = "Could not hear clearly. Try again."
            }

            override fun onResults(results: Bundle?) {
                isListening.value = false
                statusText.value = "Tap orb to speak"
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!matches.isNullOrEmpty()) {
                    updateSpeechLocale(results?.getString(SpeechRecognizer.DETECTED_LANGUAGE), matches[0])
                    handleCommand(matches[0])
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onLanguageDetection(results: Bundle) {
                updateSpeechLocale(results.getString(SpeechRecognizer.DETECTED_LANGUAGE), "")
            }
        })

        setContent {
            MayaScreen(
                isListening = isListening.value,
                status = statusText.value,
                response = responseText.value,
                voiceLanguage = preferredSpeechLocale.getDisplayLanguage(Locale.ENGLISH),
                onOrbClick = { checkPermissionAndListen() },
                onLanguageClick = { toggleSpeechLanguage() }
            )
        }
    }

    private fun checkPermissionAndListen() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startListening()
        } else {
            requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startListening() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, preferredSpeechLocale.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, preferredSpeechLocale.toLanguageTag())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, true)
                putStringArrayListExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                    arrayListOf("en-IN", "hi-IN")
                )
                putStringArrayListExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES,
                    arrayListOf("en-IN", "hi-IN")
                )
            }
        }
        speechRecognizer.startListening(intent)
    }

    private fun handleCommand(rawCommand: String) {
        val cmd = rawCommand.lowercase(Locale.getDefault())
        responseText.value = "You: $rawCommand"

        when {
            WHATSAPP_NAME_COMMAND.matches(rawCommand) -> {
                val match = WHATSAPP_NAME_COMMAND.matchEntire(rawCommand)!!
                openWhatsAppShare(match.groupValues[2].trim(), match.groupValues[1].trim())
            }
            WHATSAPP_NUMBER_COMMAND.matches(rawCommand) -> {
                val match = WHATSAPP_NUMBER_COMMAND.matchEntire(rawCommand)!!
                openWhatsAppChat(match.groupValues[1], match.groupValues[2].trim())
            }
            CALL_COMMAND.matches(rawCommand) -> {
                openDialer(CALL_COMMAND.matchEntire(rawCommand)!!.groupValues[1])
            }
            cmd == "open chatgpt" || cmd == "chatgpt kholo" -> {
                speak("Opening ChatGPT")
                openApp("com.openai.chatgpt", "https://chatgpt.com")
            }
            cmd == "youtube" || cmd.startsWith("open youtube") || cmd.startsWith("launch youtube") -> {
                speak("Opening YouTube")
                openApp("com.google.android.youtube", "https://www.youtube.com")
            }
            cmd == "whatsapp" || cmd.startsWith("open whatsapp") || cmd.startsWith("launch whatsapp") -> {
                speak("Opening WhatsApp")
                openApp("com.whatsapp", "https://www.whatsapp.com")
            }
            cmd == "instagram" || cmd.startsWith("open instagram") || cmd.startsWith("launch instagram") -> {
                speak("Opening Instagram")
                openApp("com.instagram.android", "https://www.instagram.com")
            }
            cmd == "google" || cmd.startsWith("open google") || cmd.startsWith("launch google") -> {
                speak("Opening Google")
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))
                startActivity(intent)
            }
            cmd == "time" || cmd.contains("what time is it") || cmd.contains("current time") -> {
                val time = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
                val reply = "The time is $time"
                responseText.value = reply
                speak(reply)
            }
            cmd.startsWith("search ") -> {
                val query = cmd.removePrefix("search").trim()
                speak("Searching for $query")
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}"))
                startActivity(intent)
            }
            else -> {
                askAssistant(rawCommand)
            }
        }
    }

    private fun updateSpeechLocale(detectedLanguage: String?, recognizedText: String) {
        preferredSpeechLocale = when {
            containsHindiText(recognizedText) || detectedLanguage?.startsWith("hi", ignoreCase = true) == true ->
                Locale("hi", "IN")
            detectedLanguage?.startsWith("en", ignoreCase = true) == true ->
                Locale("en", "IN")
            else -> preferredSpeechLocale
        }
    }

    private fun toggleSpeechLanguage() {
        preferredSpeechLocale = if (preferredSpeechLocale.language == "hi") {
            Locale("en", "IN")
        } else {
            Locale("hi", "IN")
        }
        val languageName = preferredSpeechLocale.getDisplayLanguage(Locale.ENGLISH)
        statusText.value = "Voice set to $languageName"
        speak(if (preferredSpeechLocale.language == "hi") "हिंदी चुनी गई" else "English selected")
    }

    private fun openDialer(rawNumber: String) {
        val number = rawNumber.filter { it.isDigit() || it == '+' }
        if (number.isBlank() || number == "+") {
            responseText.value = "I couldn't find a valid phone number."
            speak(responseText.value)
            return
        }

        try {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
            responseText.value = "Opening the dialer for $number"
            speak("Opening the dialer")
        } catch (_: ActivityNotFoundException) {
            responseText.value = "No dialer app is available on this device."
            speak(responseText.value)
        }
    }

    private fun openWhatsAppShare(message: String, contactName: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            setPackage("com.whatsapp")
            putExtra(Intent.EXTRA_TEXT, message)
        }

        try {
            startActivity(intent)
            responseText.value = "Choose $contactName in WhatsApp to send the pre-filled message."
            speak("Your message for $contactName is ready in WhatsApp")
        } catch (_: ActivityNotFoundException) {
            openWhatsAppWeb(message, null)
        }
    }

    private fun openWhatsAppChat(rawNumber: String, message: String) {
        var number = rawNumber.filter { it.isDigit() }
        if (number.length == 10) {
            number = "91$number"
        }
        if (number.isBlank()) {
            responseText.value = "I couldn't find a valid WhatsApp number."
            speak(responseText.value)
            return
        }

        openWhatsAppWeb(message, number)
    }

    private fun openWhatsAppWeb(message: String, number: String?) {
        val recipient = number?.let { "$it/" } ?: ""
        val uri = Uri.parse("https://wa.me/$recipient?text=${Uri.encode(message)}")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp"))
            responseText.value = if (number == null) {
                "Choose the recipient in WhatsApp; your message is pre-filled."
            } else {
                "Your message is ready in WhatsApp."
            }
            speak("Your message is ready in WhatsApp")
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
                responseText.value = "Opening WhatsApp with your message pre-filled."
                speak("Opening WhatsApp with your message")
            } catch (_: ActivityNotFoundException) {
                responseText.value = "WhatsApp or a browser is not available."
                speak(responseText.value)
            }
        }
    }

    private fun askAssistant(question: String) {
        val openAiApiKey = BuildConfig.OPENAI_API_KEY.trim()
        val geminiApiKey = BuildConfig.GEMINI_API_KEY.trim()
        val useOpenAi = openAiApiKey.isNotBlank() && openAiApiKey != "YOUR_OPENAI_API_KEY"
        val useGemini = geminiApiKey.isNotBlank() && geminiApiKey != "YOUR_GEMINI_API_KEY"
        if (!useOpenAi && !useGemini) {
            statusText.value = "AI API key required"
            responseText.value = "Set OPENAI_API_KEY or GEMINI_API_KEY in Gradle project properties."
            speak(responseText.value)
            return
        }

        statusText.value = "Thinking..."
        responseText.value = "Thinking..."
        val replyLanguage = if (
            preferredSpeechLocale.language == "hi" || containsHindiText(question)
        ) "Hindi" else "English"

        networkExecutor.execute {
            try {
                val provider = if (useOpenAi) "OpenAI" else "Gemini"
                val reply = if (useOpenAi) {
                    requestOpenAiReply(openAiApiKey, question, replyLanguage)
                } else {
                    requestGeminiReply(geminiApiKey, question, replyLanguage)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    statusText.value = "$provider reply - tap orb to speak"
                    responseText.value = reply
                    speak(reply)
                }
            } catch (error: IOException) {
                showAiError(error.message ?: "Network request failed.")
            } catch (_: JSONException) {
                showAiError("The AI service returned an unreadable response.")
            }
        }
    }

    @Throws(IOException::class, JSONException::class)
    private fun requestGeminiReply(apiKey: String, question: String, replyLanguage: String): String {
        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
        val prompt = "Answer the following question in $replyLanguage. Be helpful and concise.\n\n$question"
        val requestBody = JSONObject().put(
            "contents",
            org.json.JSONArray().put(
                JSONObject().put(
                    "parts",
                    org.json.JSONArray().put(JSONObject().put("text", prompt))
                )
            )
        )
        val response = postJsonRequest(endpoint, "x-goog-api-key", apiKey, requestBody, "Gemini")
        val parts = response
            .getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
        val reply = (0 until parts.length())
            .mapNotNull { index -> parts.getJSONObject(index).optString("text").takeIf(String::isNotBlank) }
            .joinToString("\n")
            .trim()
        if (reply.isBlank()) {
            throw IOException("Gemini returned an empty reply.")
        }
        return reply
    }

    @Throws(IOException::class, JSONException::class)
    private fun requestOpenAiReply(apiKey: String, question: String, replyLanguage: String): String {
        val requestBody = JSONObject()
            .put("model", "gpt-4o-mini")
            .put(
                "messages",
                org.json.JSONArray()
                    .put(
                        JSONObject()
                            .put("role", "system")
                            .put("content", "Answer helpfully and concisely in $replyLanguage.")
                    )
                    .put(JSONObject().put("role", "user").put("content", question))
            )
        val response = postJsonRequest(
            "https://api.openai.com/v1/chat/completions",
            "Authorization",
            "Bearer $apiKey",
            requestBody,
            "OpenAI"
        )
        val reply = response
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .optString("content")
            .trim()
        if (reply.isBlank()) {
            throw IOException("OpenAI returned an empty reply.")
        }
        return reply
    }

    @Throws(IOException::class, JSONException::class)
    private fun postJsonRequest(
        endpoint: String,
        apiKeyHeader: String,
        apiKey: String,
        requestBody: JSONObject,
        provider: String
    ): JSONObject {
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.doOutput = true
            connection.setRequestProperty(apiKeyHeader, apiKey)
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { output ->
                output.write(requestBody.toString().toByteArray(Charsets.UTF_8))
            }

            val statusCode = connection.responseCode
            val responseStream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val responseBody = responseStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (statusCode !in 200..299) {
                throw IOException("$provider request failed (HTTP $statusCode).")
            }
            return JSONObject(responseBody)
        } finally {
            connection.disconnect()
        }
    }

    private fun showAiError(message: String) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            statusText.value = "AI request failed"
            responseText.value = message
            speak(message)
        }
    }

    private fun containsHindiText(text: String): Boolean =
        text.any { it in '\u0900'..'\u097F' }

    private fun openApp(packageName: String, fallbackUrl: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl))
            startActivity(webIntent)
        }
    }

    private fun speak(text: String) {
        if (!isTtsReady) return
        val desiredLocale = if (containsHindiText(text)) Locale("hi", "IN") else preferredSpeechLocale
        if (tts.isLanguageAvailable(desiredLocale) >= TextToSpeech.LANG_AVAILABLE) {
            tts.language = desiredLocale
        } else if (tts.isLanguageAvailable(Locale("en", "IN")) >= TextToSpeech.LANG_AVAILABLE) {
            tts.language = Locale("en", "IN")
        }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, null)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isTtsReady = true
            if (tts.isLanguageAvailable(Locale("en", "IN")) >= TextToSpeech.LANG_AVAILABLE) {
                tts.language = Locale("en", "IN")
            } else if (tts.isLanguageAvailable(Locale("hi", "IN")) >= TextToSpeech.LANG_AVAILABLE) {
                tts.language = Locale("hi", "IN")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        networkExecutor.shutdownNow()
        speechRecognizer.destroy()
        tts.shutdown()
    }

    private companion object {
        val WHATSAPP_NAME_COMMAND =
            Regex("^send\\s+whatsapp\\s+message\\s+to\\s+(.+?)\\s+saying\\s+(.+)$", RegexOption.IGNORE_CASE)
        val WHATSAPP_NUMBER_COMMAND =
            Regex("^whatsapp\\s+([+\\d][+\\d\\s().-]*)\\s+(.+)$", RegexOption.IGNORE_CASE)
        val CALL_COMMAND = Regex("^call\\s+(.+)$", RegexOption.IGNORE_CASE)
    }
}

@Composable
fun MayaScreen(
    isListening: Boolean,
    status: String,
    response: String,
    voiceLanguage: String,
    onOrbClick: () -> Unit,
    onLanguageClick: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "orb")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isListening) 1.25f else 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isListening) 600 else 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0E17)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(32.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Text(
                text = "MAYA AI",
                color = Color(0xFF64B5F6),
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 4.sp
            )

            Text(
                text = "Voice: $voiceLanguage (India) - tap to switch",
                color = Color(0xFFB0BEC5),
                fontSize = 14.sp,
                modifier = Modifier.clickable { onLanguageClick() }
            )

            Box(
                modifier = Modifier
                    .size(180.dp)
                    .scale(pulse)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = if (isListening) {
                                listOf(Color(0xFF00E5FF), Color(0xFF2979FF), Color(0xFF651FFF))
                            } else {
                                listOf(Color(0xFF4FC3F7), Color(0xFF1E88E5), Color(0xFF311B92))
                            }
                        )
                    )
                    .clickable { onOrbClick() }
            )

            Text(
                text = status,
                color = Color(0xFFB0BEC5),
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium
            )

            Text(
                text = response,
                color = Color.White,
                fontSize = 20.sp,
                textAlign = TextAlign.Center,
                lineHeight = 28.sp
            )
        }
    }
}
