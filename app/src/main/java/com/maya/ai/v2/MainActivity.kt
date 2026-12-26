package com.maya.ai.v2

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

enum class SpeechLanguage(val tag: String, val label: String) {
    ENGLISH("en-IN", "English"),
    HINDI("hi-IN", "हिंदी")
}

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {

    private lateinit var speechRecognizer: SpeechRecognizer
    private lateinit var tts: TextToSpeech
    private val aiExecutor = Executors.newSingleThreadExecutor()

    private var statusText = mutableStateOf("Tap orb to speak")
    private var responseText = mutableStateOf("Hi, I am Maya AI")
    private var isListening = mutableStateOf(false)
    private var selectedLanguage = mutableStateOf(SpeechLanguage.ENGLISH)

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
                    handleCommand(matches[0])
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        setContent {
            MayaScreen(
                isListening = isListening.value,
                status = statusText.value,
                response = responseText.value,
                language = selectedLanguage.value,
                onLanguageToggle = { toggleLanguage() },
                onOrbClick = { checkPermissionAndListen() }
            )
        }
    }

    private fun toggleLanguage() {
        selectedLanguage.value = if (selectedLanguage.value == SpeechLanguage.ENGLISH) {
            SpeechLanguage.HINDI
        } else {
            SpeechLanguage.ENGLISH
        }
        if (::tts.isInitialized) {
            tts.language = Locale.forLanguageTag(selectedLanguage.value.tag)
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
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, selectedLanguage.value.tag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, selectedLanguage.value.tag)
        }
        speechRecognizer.startListening(intent)
    }

    private fun handleCommand(rawCommand: String) {
        val cmd = rawCommand.lowercase(Locale.ROOT).trim()

        val namedWhatsAppMessage = Regex(
            "^send whatsapp message to (.+?) saying (.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(rawCommand.trim())
        val numberWhatsAppMessage = Regex(
            "^whatsapp\\s+(\\+?\\d{6,15})\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).matchEntire(cmd)
        val callCommand = Regex("^call\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(cmd)

        when {
            namedWhatsAppMessage != null -> {
                openWhatsAppShare(
                    namedWhatsAppMessage.groupValues[1].trim(),
                    namedWhatsAppMessage.groupValues[2].trim()
                )
            }
            numberWhatsAppMessage != null -> {
                openWhatsAppChat(
                    numberWhatsAppMessage.groupValues[1],
                    numberWhatsAppMessage.groupValues[2].trim()
                )
            }
            callCommand != null -> {
                dialNumber(callCommand.groupValues[1])
            }
            cmd.contains("youtube") -> {
                speak("Opening YouTube")
                openApp("com.google.android.youtube", "https://www.youtube.com")
            }
            cmd.contains("whatsapp") -> {
                speak("Opening WhatsApp")
                openApp("com.whatsapp", "https://www.whatsapp.com")
            }
            cmd.contains("instagram") -> {
                speak("Opening Instagram")
                openApp("com.instagram.android", "https://www.instagram.com")
            }
            cmd.contains("google") -> {
                speak("Opening Google")
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")))
            }
            cmd.contains("time") -> {
                val time = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
                val reply = "The time is $time"
                responseText.value = reply
                speak(reply)
            }
            cmd.contains("search") -> {
                val query = cmd.replaceFirst(Regex("\\bsearch\\b"), "").trim()
                speak("Searching for $query")
                val intent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}")
                )
                startActivity(intent)
            }
            else -> askGemini(rawCommand)
        }
    }

    private fun openWhatsAppChat(phoneNumber: String, message: String) {
        val digits = phoneNumber.filter(Char::isDigit)
        if (digits.length !in 6..15) {
            respond("That WhatsApp number doesn't look valid.")
            return
        }
        val uri = Uri.parse("https://wa.me/$digits?text=${Uri.encode(message)}")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            statusText.value = "Opening WhatsApp..."
        } catch (_: ActivityNotFoundException) {
            respond("No app is available to open this WhatsApp message.")
        }
    }

    private fun openWhatsAppShare(name: String, message: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            setPackage("com.whatsapp")
            putExtra(Intent.EXTRA_TEXT, message)
        }
        try {
            startActivity(intent)
            statusText.value = "Choose $name in WhatsApp"
        } catch (_: ActivityNotFoundException) {
            respond("WhatsApp isn't installed. Install it to send a message to $name.")
        }
    }

    private fun dialNumber(rawNumber: String) {
        val number = rawNumber.filter { it.isDigit() || it == '+' }
        if (number.isEmpty() || number.count(Char::isDigit) < 3) {
            respond("That phone number doesn't look valid.")
            return
        }
        startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
    }

    private fun askGemini(question: String) {
        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isBlank()) {
            respond("Gemini isn't configured yet. Add the GEMINI_API_KEY build secret.")
            return
        }

        responseText.value = question
        statusText.value = "Thinking..."
        aiExecutor.execute {
            val reply = try {
                requestGemini(question, apiKey)
            } catch (_: IOException) {
                "I couldn't reach Gemini just now. Please try again."
            } catch (_: JSONException) {
                "Gemini returned an unreadable response. Please try again."
            }
            runOnUiThread {
                responseText.value = reply
                statusText.value = "Tap orb to speak"
                speak(reply)
            }
        }
    }

    private fun requestGemini(question: String, apiKey: String): String {
        val connection = URL(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
        ).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("x-goog-api-key", apiKey)

            val requestBody = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", question))
                        )
                    )
                )
                .toString()
            connection.outputStream.use { it.write(requestBody.toByteArray(Charsets.UTF_8)) }

            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                throw IOException("Gemini returned HTTP $statusCode")
            }
            val responseBody = connection.inputStream.bufferedReader().use { it.readText() }
            val parts = JSONObject(responseBody)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
            return (0 until parts.length())
                .mapNotNull { parts.optJSONObject(it)?.optString("text") }
                .filter(String::isNotBlank)
                .joinToString("\n")
                .ifBlank { "Gemini returned an empty response. Please try again." }
        } finally {
            connection.disconnect()
        }
    }

    private fun respond(message: String) {
        responseText.value = message
        statusText.value = "Tap orb to speak"
        speak(message)
    }

    private fun openApp(packageName: String, fallbackUrl: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)))
        }
    }

    private fun speak(text: String) {
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, null)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.language = Locale.forLanguageTag(selectedLanguage.value.tag)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        speechRecognizer.destroy()
        tts.shutdown()
        aiExecutor.shutdownNow()
    }
}

@Composable
fun MayaScreen(
    isListening: Boolean,
    status: String,
    response: String,
    language: SpeechLanguage,
    onLanguageToggle: () -> Unit,
    onOrbClick: () -> Unit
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
            verticalArrangement = Arrangement.spacedBy(24.dp),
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
                text = "${language.label}  •  Tap to change",
                color = Color(0xFF90CAF9),
                fontSize = 14.sp,
                modifier = Modifier.clickable { onLanguageToggle() }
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
