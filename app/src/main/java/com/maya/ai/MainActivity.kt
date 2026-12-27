package com.maya.ai

import android.Manifest
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.maya.ai.ai.AiClient
import com.maya.ai.data.*
import com.maya.ai.reminder.ReminderReceiver
import com.maya.ai.service.MayaListeningService
import com.maya.ai.voice.VoiceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.cos
import kotlin.math.sin

enum class MayaState { IDLE, LISTENING, THINKING, SPEAKING }
data class PendingAction(val type: String, val target: String, val message: String = "")

class MainActivity : ComponentActivity() {
    private lateinit var prefs: PrefsManager
    private var voiceManager: VoiceManager? = null
    private var speechRecognizer: SpeechRecognizer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)
        ReminderReceiver.scheduleAll(this, prefs)

        setContent {
            val scope = rememberCoroutineScope()
            val ctx = LocalContext.current
            var availableVoiceNames by remember { mutableStateOf(listOf<String>()) }
            var currentTab by remember { mutableStateOf(0) }
            var mayaState by remember { mutableStateOf(MayaState.IDLE) }
            var wallpaper3D by remember { mutableStateOf(prefs.wallpaper3D) }
            var userTitle by remember { mutableStateOf(prefs.userTitle) }
            var messages by remember { mutableStateOf(prefs.getChatHistory()) }
            var inputText by remember { mutableStateOf("") }
            var pendingAction by remember { mutableStateOf<PendingAction?>(null) }
            var showGoodNightDialog by remember { mutableStateOf(false) }

            LaunchedEffect(Unit) {
                voiceManager = VoiceManager(ctx, prefs) { voices ->
                    availableVoiceNames = voices.map { it.name }
                }
            }

            val permLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { }

            fun appendMsg(msg: ChatMessage) {
                val updated = messages + msg
                messages = updated
                prefs.saveChatHistory(updated)
            }

            fun speakAndTrack(text: String) {
                mayaState = MayaState.SPEAKING
                voiceManager?.speak(text)
                scope.launch {
                    kotlinx.coroutines.delay(2500)
                    if (mayaState == MayaState.SPEAKING) mayaState = MayaState.IDLE
                }
            }

            val photoPicker = rememberLauncherForActivityResult(
                ActivityResultContracts.GetContent()
            ) { uri: Uri? ->
                if (uri != null) {
                    val title = userTitle.ifBlank { "Boss" }
                    appendMsg(ChatMessage(true, "[Photo attached] Is photo ko explain karo."))
                    mayaState = MayaState.THINKING
                    scope.launch {
                        val b64 = encodeUriToBase64(ctx, uri)
                        if (b64.isNullOrBlank()) {
                            appendMsg(ChatMessage(false, "Photo read nahi ho paya, $title. Dobara try karein."))
                            mayaState = MayaState.IDLE
                            return@launch
                        }
                        val prompt = "Address the user as $title. Describe what is in this photo clearly and concisely in ${prefs.language}."
                        val res = AiClient.ask(
                            prefs = prefs,
                            prompt = prompt,
                            imageBase64 = b64,
                            imageMimeType = "image/jpeg"
                        )
                        res.onSuccess { reply ->
                            appendMsg(ChatMessage(false, reply))
                            speakAndTrack(reply)
                        }.onFailure { err ->
                            appendMsg(ChatMessage(false, "Photo AI Error: ${err.message ?: "Failed"}"))
                            mayaState = MayaState.IDLE
                        }
                    }
                }
            }

            LaunchedEffect(Unit) {
                val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
                permLauncher.launch(perms.toTypedArray())
            }

            fun handleUserPrompt(rawPrompt: String) {
                val prompt = rawPrompt.trim()
                if (prompt.isBlank()) return
                appendMsg(ChatMessage(true, prompt))
                val lower = prompt.lowercase(Locale.ROOT)
                val title = userTitle.ifBlank { "Boss" }

                try {
                    when {
                        lower.startsWith("whatsapp ") -> {
                            val rest = prompt.substringAfter(" ").trim()
                            val parts = rest.split(" ", limit = 2)
                            val number = parts[0].filter { it.isDigit() || it == '+' }
                            val msg = parts.getOrNull(1) ?: "Hello"
                            if (number.isNotBlank()) {
                                pendingAction = PendingAction("whatsapp", number, msg)
                                val r = "Ji $title, WhatsApp message confirm karein: $number ko '$msg'"
                                appendMsg(ChatMessage(false, r))
                                speakAndTrack(r)
                                return
                            }
                        }
                        lower.startsWith("call ") -> {
                            val number = prompt.substringAfter(" ").filter { it.isDigit() || it == '+' }
                            if (number.isNotBlank()) {
                                pendingAction = PendingAction("call", number)
                                val r = "Ji $title, call confirm karein: $number"
                                appendMsg(ChatMessage(false, r))
                                speakAndTrack(r)
                                return
                            }
                        }
                        lower.contains("time") || lower.contains("samay") -> {
                            val t = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
                            val r = "$title, abhi time hai $t."
                            appendMsg(ChatMessage(false, r))
                            speakAndTrack(r)
                            return
                        }
                        lower.contains("date") || lower.contains("aaj ki tarikh") -> {
                            val d = SimpleDateFormat("dd MMMM yyyy", Locale.getDefault()).format(Date())
                            val r = "$title, aaj ki date hai $d."
                            appendMsg(ChatMessage(false, r))
                            speakAndTrack(r)
                            return
                        }
                        lower.contains("battery") -> {
                            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                            val r = "$title, aapki battery $pct percent hai."
                            appendMsg(ChatMessage(false, r))
                            speakAndTrack(r)
                            return
                        }
                        lower.contains("youtube") -> {
                            val i = ctx.packageManager.getLaunchIntentForPackage("com.google.android.youtube")
                                ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com"))
                            startActivity(i)
                            val r = "Ji $title, YouTube khol rahi hoon."
                            appendMsg(ChatMessage(false, r))
                            speakAndTrack(r)
                            return
                        }
                        lower.contains("camera") -> {
                            startActivity(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
                            val r = "Ji $title, Camera khol rahi hoon."
                            appendMsg(ChatMessage(false, r))
                            speakAndTrack(r)
                            return
                        }
                        lower.contains("alarm") -> {
                            startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS))
                            val r = "Alarm screen khol di hai, $title."
                            appendMsg(ChatMessage(false, r))
                            speakAndTrack(r)
                            return
                        }
                        lower.startsWith("search ") -> {
                            val q = prompt.substringAfter(" ").trim()
                            startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://www.google.com/search?q=${Uri.encode(q)}")
                                )
                            )
                            val r = "Google par search kar rahi hoon: $q"
                            appendMsg(ChatMessage(false, r))
                            speakAndTrack(r)
                            return
                        }
                        lower.startsWith("open ") -> {
                            val appName = prompt.substringAfter(" ").trim()
                            val launched = tryLaunchApp(ctx, appName)
                            val r = if (launched) "$appName khol rahi hoon, $title."
                            else "$appName phone mein nahi mila."
                            appendMsg(ChatMessage(false, r))
                            speakAndTrack(r)
                            return
                        }
                        lower.contains("good night") -> {
                            showGoodNightDialog = true
                            val r = "Good night $title! Kya aapne dinner kar liya aur kal ke tasks ready hain?"
                            appendMsg(ChatMessage(false, r))
                            speakAndTrack(r)
                            return
                        }
                    }
                } catch (e: Exception) {
                    appendMsg(ChatMessage(false, "Action error: ${e.message}"))
                    return
                }

                mayaState = MayaState.THINKING
                scope.launch {
                    val result = AiClient.ask(prefs, "Address the user as $title. User says: $prompt")
                    result.onSuccess { reply ->
                        appendMsg(ChatMessage(false, reply))
                        speakAndTrack(reply)
                    }.onFailure { err ->
                        val msg = "Error: ${err.message ?: "Request failed"}"
                        appendMsg(ChatMessage(false, msg, failed = true, retryPrompt = prompt))
                        mayaState = MayaState.IDLE
                    }
                }
            }

            fun startListening() {
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                    return
                }
                voiceManager?.stop()
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(ctx).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) { mayaState = MayaState.LISTENING }
                        override fun onBeginningOfSpeech() { mayaState = MayaState.LISTENING }
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() { mayaState = MayaState.THINKING }
                        override fun onError(error: Int) { mayaState = MayaState.IDLE }
                        override fun onResults(results: Bundle?) {
                            val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                            if (!spoken.isNullOrBlank()) handleUserPrompt(spoken) else mayaState = MayaState.IDLE
                        }
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (prefs.language == "English") "en-IN" else "hi-IN")
                }
                speechRecognizer?.startListening(intent)
            }

            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF9E7BFF), secondary = Color(0xFF4CC9F0))) {
                Scaffold(
                    containerColor = Color.Transparent,
                    bottomBar = {
                        NavigationBar(containerColor = Color(0xE6100926)) {
                            NavigationBarItem(selected = currentTab == 0, onClick = { currentTab = 0 }, icon = { Icon(Icons.Default.Mic, null) }, label = { Text("MAYA") })
                            NavigationBarItem(selected = currentTab == 1, onClick = { currentTab = 1 }, icon = { Icon(Icons.Default.Favorite, null) }, label = { Text("Care") })
                            NavigationBarItem(selected = currentTab == 2, onClick = { currentTab = 2 }, icon = { Icon(Icons.Default.Mood, null) }, label = { Text("Mood") })
                            NavigationBarItem(selected = currentTab == 3, onClick = { currentTab = 3 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
                        }
                    }
                ) { padding ->
                    Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                        Maya3DWallpaperBackground(theme = wallpaper3D, state = mayaState)
                        when (currentTab) {
                            0 -> HomeScreen(
                                mayaState = mayaState,
                                avatarIndex = prefs.avatarIndex,
                                online = isOnline(ctx),
                                providerName = if (prefs.backendUrl.isNotBlank()) "Custom Backend" else prefs.selectedProvider.displayName,
                                messages = messages,
                                inputText = inputText,
                                onInputChange = { inputText = it },
                                onSend = { handleUserPrompt(inputText); inputText = "" },
                                onRetry = { handleUserPrompt(it) },
                                onClearChat = { prefs.clearChatHistory(); messages = emptyList() },
                                onMicStart = { startListening() },
                                onMicStop = { speechRecognizer?.stopListening(); voiceManager?.stop(); mayaState = MayaState.IDLE },
                                onPhotoPick = { photoPicker.launch("image/*") },
                                onGoodNight = { showGoodNightDialog = true },
                                onEmergencyCall = { pendingAction = PendingAction("call", prefs.emergencyPhone) },
                                onEmergencySms = { pendingAction = PendingAction("sms", prefs.emergencyPhone, "Emergency! Mujhe madad ki zaroorat hai.") }
                            )
                            1 -> PersonalCareScreen(prefs, ctx)
                            2 -> MoodScreen(prefs)
                            3 -> SettingsScreen(
                                prefs = prefs,
                                ctx = ctx,
                                voiceManager = voiceManager,
                                availableVoices = availableVoiceNames,
                                onVoiceUpdated = { voiceManager?.applySavedVoice() },
                                onWallpaperChanged = { wallpaper3D = it },
                                onTitleChanged = { userTitle = it },
                                onBackupRestored = {
                                    messages = prefs.getChatHistory()
                                    wallpaper3D = prefs.wallpaper3D
                                    userTitle = prefs.userTitle
                                    ReminderReceiver.scheduleAll(ctx, prefs)
                                }
                            )
                        }
                    }
                }

                pendingAction?.let { act ->
                    AlertDialog(
                        onDismissRequest = { pendingAction = null },
                        title = { Text("Confirm ${act.type.uppercase()}") },
                        text = {
                            Text(
                                if (act.target.isBlank()) "Settings mein phone number set karein."
                                else "Kya aap ${act.target} par ${act.type} karna chahte hain?" +
                                    if (act.message.isNotBlank()) "\nMessage: ${act.message}" else ""
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                if (act.target.isNotBlank()) {
                                    try {
                                        when (act.type) {
                                            "call" -> startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${act.target}")))
                                            "sms" -> startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${act.target}")).apply {
                                                putExtra("sms_body", act.message)
                                            })
                                            "whatsapp" -> {
                                                val clean = act.target.filter { it.isDigit() }
                                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$clean?text=${Uri.encode(act.message)}")))
                                            }
                                        }
                                    } catch (e: Exception) {
                                        Toast.makeText(ctx, "Action failed: ${e.message}", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                pendingAction = null
                            }) { Text("Confirm") }
                        },
                        dismissButton = { TextButton(onClick = { pendingAction = null }) { Text("Cancel") } }
                    )
                }

                if (showGoodNightDialog) {
                    AlertDialog(
                        onDismissRequest = { showGoodNightDialog = false },
                        title = { Text("Good Night Mode") },
                        text = { Text("Kya aapne dinner kar liya? Kal ke tasks ready hain? Bedtime ke liye DND / Sound settings kholni hain?") },
                        confirmButton = {
                            TextButton(onClick = {
                                startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
                                showGoodNightDialog = false
                            }) { Text("Sound/Night Settings") }
                        },
                        dismissButton = { TextButton(onClick = { showGoodNightDialog = false }) { Text("Close") } }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        voiceManager?.shutdown()
        super.onDestroy()
    }

    private suspend fun encodeUriToBase64(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return@withContext null
            val bitmap = BitmapFactory.decodeStream(input)
            input.close()
            if (bitmap == null) return@withContext null
            val maxDim = 800
            val ratio = minOf(maxDim.toFloat() / bitmap.width, maxDim.toFloat() / bitmap.height, 1f)
            val scaled = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1),
                true
            )
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 75, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    private fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val cap = cm.getNetworkCapabilities(net) ?: return false
        return cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun tryLaunchApp(context: Context, name: String): Boolean {
        return try {
            val pm = context.packageManager
            val apps = pm.getInstalledApplications(0)
            val match = apps.firstOrNull {
                pm.getApplicationLabel(it).toString().contains(name, ignoreCase = true)
            }
            if (match != null) {
                pm.getLaunchIntentForPackage(match.packageName)?.let { context.startActivity(it); true } ?: false
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }
}

@Composable
fun Maya3DWallpaperBackground(theme: Wallpaper3D, state: MayaState) {
    val inf = rememberInfiniteTransition(label = "bg3d")
    val phase by inf.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(if (state == MayaState.IDLE) 12000 else 5500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )
    val accent = when (state) {
        MayaState.LISTENING -> Color(0xFF4CC9F0)
        MayaState.THINKING -> Color(0xFFB5179E)
        MayaState.SPEAKING -> Color(0xFF9E7BFF)
        MayaState.IDLE -> Color(0xFF6C63FF)
    }

    Canvas(modifier = Modifier.fillMaxSize().background(
        Brush.verticalGradient(listOf(Color(0xFF09041A), Color(0xFF140B33), Color(0xFF061026)))
    )) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h * 0.30f

        when (theme) {
            Wallpaper3D.NEON_GALAXY -> {
                for (i in 1..3) {
                    val r = 110f * i + sin(phase + i) * 18f
                    drawCircle(color = accent.copy(alpha = 0.20f / i), radius = r, center = Offset(cx, cy), style = Stroke(width = 3f))
                }
                for (p in 0..22) {
                    val angle = phase + p * 0.45f
                    val dist = 80f + (p % 5) * 75f
                    val px = cx + cos(angle) * dist
                    val py = cy + sin(angle) * dist * 1.45f
                    drawCircle(color = Color(0xFF4CC9F0).copy(alpha = 0.35f), radius = 3f + (p % 3), center = Offset(px, py))
                }
            }
            Wallpaper3D.CYBER_GRID -> {
                val horizonY = h * 0.48f
                val step = 55f
                val offset = (phase / (Math.PI * 2).toFloat()) * step
                var y = horizonY + offset
                while (y < h) {
                    drawLine(accent.copy(alpha = 0.28f), Offset(0f, y), Offset(w, y), strokeWidth = 1.5f)
                    y += step
                }
                for (i in -6..6) {
                    drawLine(Color(0xFF4CC9F0).copy(alpha = 0.22f), Offset(cx + i * 28f, horizonY), Offset(cx + i * 160f, h), strokeWidth = 1.5f)
                }
            }
            Wallpaper3D.AURORA_WAVES -> {
                for (i in 0..2) {
                    val waveY = h * (0.28f + i * 0.24f) + sin(phase + i * 1.2f) * 40f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(accent.copy(alpha = 0.28f), Color.Transparent),
                            center = Offset(cx + cos(phase + i) * 140f, waveY),
                            radius = 340f
                        ),
                        center = Offset(cx + cos(phase + i) * 140f, waveY),
                        radius = 340f
                    )
                }
            }
        }
    }
}

@Composable
fun MayaOrbAvatar(state: MayaState, avatarIndex: Int) {
    val inf = rememberInfiniteTransition(label = "orb")
    val pulse by inf.animateFloat(
        initialValue = 0.9f,
        targetValue = if (state == MayaState.IDLE) 1.0f else 1.18f,
        animationSpec = infiniteRepeatable(
            tween(if (state == MayaState.SPEAKING) 450 else 1100),
            RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val glowColor = when (state) {
        MayaState.LISTENING -> Color(0xFF4CC9F0)
        MayaState.THINKING -> Color(0xFFB5179E)
        MayaState.SPEAKING -> Color(0xFF9E7BFF)
        MayaState.IDLE -> Color(0xFF6C63FF)
    }
    val resId = when (avatarIndex) {
        1 -> R.drawable.maya_avatar_blue
        2 -> R.drawable.maya_avatar_rose
        else -> R.drawable.maya_avatar_purple
    }

    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(145.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(color = glowColor.copy(alpha = 0.35f), radius = (size.minDimension / 2f) * pulse)
            drawCircle(color = glowColor.copy(alpha = 0.18f), radius = (size.minDimension / 2.3f) * pulse)
        }
        Image(
            painter = painterResource(id = resId),
            contentDescription = "MAYA Anime Avatar",
            modifier = Modifier.size(96.dp).clip(CircleShape).border(2.5.dp, glowColor, CircleShape)
        )
    }
}

@Composable
fun HomeScreen(
    mayaState: MayaState,
    avatarIndex: Int,
    online: Boolean,
    providerName: String,
    messages: List<ChatMessage>,
    inputText: String,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onRetry: (String) -> Unit,
    onClearChat: () -> Unit,
    onMicStart: () -> Unit,
    onMicStop: () -> Unit,
    onPhotoPick: () -> Unit,
    onGoodNight: () -> Unit,
    onEmergencyCall: () -> Unit,
    onEmergencySms: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("MAYA AI", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("${if (online) "Online" else "Offline"} • $providerName", color = Color(0xFFB5A9FF), fontSize = 12.sp)
            }
            Row {
                IconButton(onClick = onGoodNight) { Icon(Icons.Default.Bedtime, "Good Night", tint = Color(0xFF9E7BFF)) }
                IconButton(onClick = onEmergencyCall) { Icon(Icons.Default.Call, "Emergency Call", tint = Color(0xFFFF6B6B)) }
                IconButton(onClick = onEmergencySms) { Icon(Icons.Default.Sms, "Emergency SMS", tint = Color(0xFFFF9F68)) }
                IconButton(onClick = onClearChat) { Icon(Icons.Default.DeleteSweep, "Clear Chat", tint = Color.LightGray) }
            }
        }

        MayaOrbAvatar(mayaState, avatarIndex)
        Text(
            when (mayaState) {
                MayaState.IDLE -> "Tap Mic, Photo, or type below"
                MayaState.LISTENING -> "Sun rahi hoon..."
                MayaState.THINKING -> "Soch rahi hoon..."
                MayaState.SPEAKING -> "Bol rahi hoon..."
            },
            color = Color(0xFF4CC9F0), fontSize = 12.sp
        )

        Spacer(Modifier.height(8.dp))

        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(messages) { msg ->
                Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = if (msg.isUser) Alignment.End else Alignment.Start) {
                    Surface(
                        color = if (msg.isUser) Color(0xCC5A3DB8) else Color(0xCC1F1A3D),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(msg.text, color = Color.White, fontSize = 14.sp)
                            if (msg.failed && msg.retryPrompt.isNotBlank()) {
                                TextButton(onClick = { onRetry(msg.retryPrompt) }) { Text("Retry") }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPhotoPick) { Icon(Icons.Default.Image, "Photo AI", tint = Color(0xFFB5A9FF)) }
            OutlinedTextField(
                value = inputText,
                onValueChange = onInputChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ask MAYA...", color = Color.Gray) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White)
            )
            IconButton(onClick = onSend) { Icon(Icons.Default.Send, "Send", tint = Color(0xFF4CC9F0)) }
            if (mayaState == MayaState.LISTENING || mayaState == MayaState.SPEAKING) {
                IconButton(onClick = onMicStop) { Icon(Icons.Default.Stop, "Stop", tint = Color(0xFFFF6B6B)) }
            } else {
                IconButton(onClick = onMicStart) { Icon(Icons.Default.Mic, "Talk", tint = Color(0xFF9E7BFF)) }
            }
        }
    }
}

@Composable
fun PersonalCareScreen(prefs: PrefsManager, ctx: Context) {
    var careEnabled by remember { mutableStateOf(prefs.personalCareEnabled) }
    var reminders by remember { mutableStateOf(prefs.getReminders()) }
    var newTitle by remember { mutableStateOf("") }
    var selectedHour by remember { mutableStateOf(9) }
    var selectedMin by remember { mutableStateOf(0) }
    var selectedDays by remember { mutableStateOf(setOf(1, 2, 3, 4, 5, 6, 7)) }
    val dayLabels = listOf(1 to "M", 2 to "T", 3 to "W", 4 to "T", 5 to "F", 6 to "S", 7 to "S")

    Column(modifier = Modifier.fillMaxSize().padding(14.dp).verticalScroll(rememberScrollState())) {
        Text("Personal Care Mode", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Enable Personal Care Reminders", color = Color.White)
            Switch(checked = careEnabled, onCheckedChange = {
                careEnabled = it
                prefs.personalCareEnabled = it
                if (it) ReminderReceiver.scheduleAll(ctx, prefs)
                else reminders.forEach { reminder -> ReminderReceiver.cancelOne(ctx, reminder.id) }
            })
        }
        Spacer(Modifier.height(8.dp))
        reminders.forEachIndexed { idx, reminder ->
            Surface(color = Color(0xCC1F1A3D), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${reminder.title} (${String.format("%02d:%02d", reminder.hour, reminder.minute)})", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("${reminder.message}\nDays: ${reminder.daysMask}", color = Color.LightGray, fontSize = 11.sp)
                    }
                    Switch(checked = reminder.enabled, onCheckedChange = { on ->
                        val updated = reminders.toMutableList()
                        updated[idx] = reminder.copy(enabled = on)
                        reminders = updated
                        prefs.saveReminders(updated)
                        if (on) ReminderReceiver.scheduleOne(ctx, updated[idx])
                        else ReminderReceiver.cancelOne(ctx, reminder.id)
                    })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Add Custom Reminder", color = Color(0xFF4CC9F0), fontWeight = FontWeight.Bold)
        OutlinedTextField(value = newTitle, onValueChange = { newTitle = it }, label = { Text("Title (e.g. Medicine / Walk)") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        Button(onClick = {
            TimePickerDialog(ctx, { _, h, m -> selectedHour = h; selectedMin = m }, selectedHour, selectedMin, true).show()
        }) { Text("Pick Time: ${String.format("%02d:%02d", selectedHour, selectedMin)}") }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            dayLabels.forEach { (num, label) ->
                FilterChip(
                    selected = selectedDays.contains(num),
                    onClick = { selectedDays = if (selectedDays.contains(num)) selectedDays - num else selectedDays + num },
                    label = { Text(label) }
                )
            }
        }
        Button(onClick = {
            if (newTitle.isNotBlank()) {
                val mask = selectedDays.sorted().joinToString(",")
                val item = ReminderItem(
                    (System.currentTimeMillis() % 100000).toInt(),
                    newTitle.trim(),
                    "Reminder: ${newTitle.trim()}",
                    selectedHour,
                    selectedMin,
                    true,
                    mask
                )
                val updated = reminders + item
                reminders = updated
                prefs.saveReminders(updated)
                ReminderReceiver.scheduleOne(ctx, item)
                newTitle = ""
            }
        }, modifier = Modifier.padding(top = 8.dp)) { Text("Add Reminder") }
    }
}

@Composable
fun MoodScreen(prefs: PrefsManager) {
    var history by remember { mutableStateOf(prefs.getMoodHistory()) }
    var feedback by remember { mutableStateOf("Aaj aap kaisa feel kar rahe hain?") }
    val moods = listOf(
        "Happy" to "Bahut accha laga sun kar! Aise hi muskurate rahiye.",
        "Normal" to "Ek shant aur balanced din bhi bahut achha hota hai.",
        "Sad" to "Koi baat nahi, kabhi kabhi aisa lagta hai. Main hoon baat karne ke liye.",
        "Tired" to "Thoda paani pi lijiye aur aaram kijiye.",
        "Stressed" to "Ek gehri saans lein. Ek-ek step karke sab handle ho jayega."
    )

    Column(modifier = Modifier.fillMaxSize().padding(14.dp).verticalScroll(rememberScrollState())) {
        Text("Daily Mood Check (Private & Local)", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(feedback, color = Color(0xFFB5A9FF), modifier = Modifier.padding(vertical = 8.dp))
        moods.forEach { (mood, message) ->
            Button(onClick = {
                prefs.addMood(mood)
                history = prefs.getMoodHistory()
                feedback = message
            }, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) { Text(mood) }
        }
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Mood History (${history.size})", color = Color.White, fontWeight = FontWeight.Bold)
            TextButton(onClick = { prefs.clearMoodHistory(); history = emptyList() }) { Text("Clear") }
        }
        val fmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())
        history.forEach { entry ->
            Text("• ${entry.mood} — ${fmt.format(Date(entry.timestamp))}", color = Color.LightGray, fontSize = 13.sp)
        }
    }
}

@Composable
fun SettingsScreen(
    prefs: PrefsManager,
    ctx: Context,
    voiceManager: VoiceManager?,
    availableVoices: List<String>,
    onVoiceUpdated: () -> Unit,
    onWallpaperChanged: (Wallpaper3D) -> Unit,
    onTitleChanged: (String) -> Unit,
    onBackupRestored: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf(prefs.selectedProvider) }
    var apiKey by remember(provider) { mutableStateOf(prefs.getApiKey(provider)) }
    var showApiKey by remember { mutableStateOf(false) }
    var model by remember(provider) { mutableStateOf(prefs.getModel(provider)) }
    var endpoint by remember(provider) { mutableStateOf(prefs.getEndpoint(provider)) }
    var backendUrl by remember { mutableStateOf(prefs.backendUrl) }
    var userTitle by remember { mutableStateOf(prefs.userTitle) }
    var wallpaper by remember { mutableStateOf(prefs.wallpaper3D) }
    var testResult by remember { mutableStateOf("") }

    var showImportDialog by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }

    var language by remember { mutableStateOf(prefs.language) }
    var voiceStyle by remember { mutableStateOf(prefs.voiceStyle) }
    var selectedVoiceName by remember { mutableStateOf(prefs.selectedVoiceName) }
    var voiceDropdownOpen by remember { mutableStateOf(false) }
    var pitch by remember { mutableStateOf(prefs.voicePitch) }
    var speed by remember { mutableStateOf(prefs.voiceSpeed) }
    var avatarIndex by remember { mutableStateOf(prefs.avatarIndex) }
    var wakeEnabled by remember { mutableStateOf(prefs.wakeWordEnabled) }
    var emName by remember { mutableStateOf(prefs.emergencyName) }
    var emPhone by remember { mutableStateOf(prefs.emergencyPhone) }

    Column(modifier = Modifier.fillMaxSize().padding(14.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("MAYA Settings", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        if (!prefs.usingEncryptedStorage) {
            Text(
                "Note: Encrypted storage unavailable on this device; using private app storage.",
                color = Color(0xFFFFB703), fontSize = 11.sp
            )
        }

        Text("Personalization & 3D Wallpaper", color = Color(0xFF4CC9F0), fontWeight = FontWeight.Bold)
        OutlinedTextField(
            value = userTitle,
            onValueChange = { userTitle = it; prefs.userTitle = it; onTitleChanged(it) },
            label = { Text("MAYA aapko kya bulaye? (e.g. Boss, Sir, Name)") },
            modifier = Modifier.fillMaxWidth()
        )
        Wallpaper3D.values().forEach { wallpaperOption ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                wallpaper = wallpaperOption
                prefs.wallpaper3D = wallpaperOption
                onWallpaperChanged(wallpaperOption)
            }) {
                RadioButton(selected = wallpaper == wallpaperOption, onClick = {
                    wallpaper = wallpaperOption
                    prefs.wallpaper3D = wallpaperOption
                    onWallpaperChanged(wallpaperOption)
                })
                Text(wallpaperOption.displayName, color = Color.White)
            }
        }

        HorizontalDivider(color = Color.DarkGray)
        Text("AI Provider", color = Color(0xFF4CC9F0), fontWeight = FontWeight.Bold)
        AiProvider.values().forEach { providerOption ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                provider = providerOption
                prefs.selectedProvider = providerOption
            }) {
                RadioButton(selected = provider == providerOption, onClick = {
                    provider = providerOption
                    prefs.selectedProvider = providerOption
                })
                Text(providerOption.displayName, color = Color.White)
            }
        }
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = { Text("${provider.displayName} API Key") },
            visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showApiKey = !showApiKey }) {
                    Icon(if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility, "Toggle key")
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Model Name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = endpoint, onValueChange = { endpoint = it }, label = { Text("API Endpoint URL") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = backendUrl, onValueChange = { backendUrl = it }, label = { Text("Optional Backend URL (overrides provider)") }, modifier = Modifier.fillMaxWidth())

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                prefs.setApiKey(provider, apiKey)
                prefs.setModel(provider, model)
                prefs.setEndpoint(provider, endpoint)
                prefs.backendUrl = backendUrl
                Toast.makeText(ctx, "API settings saved!", Toast.LENGTH_SHORT).show()
            }) { Text("Save API") }
            Button(onClick = {
                prefs.setApiKey(provider, apiKey)
                prefs.setModel(provider, model)
                prefs.setEndpoint(provider, endpoint)
                prefs.backendUrl = backendUrl
                testResult = "Testing..."
                scope.launch {
                    val result = AiClient.testConnection(prefs, provider)
                    testResult = result.fold(
                        onSuccess = { "Connected: $it" },
                        onFailure = { "Failed: ${it.message}" }
                    )
                }
            }) { Text("Test Connection") }
        }
        if (testResult.isNotBlank()) Text(testResult, color = Color(0xFFB5A9FF), fontSize = 12.sp)

        HorizontalDivider(color = Color.DarkGray)
        Text("Voice & Language", color = Color(0xFF4CC9F0), fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Hinglish", "Hindi", "English").forEach { lang ->
                FilterChip(
                    selected = language == lang,
                    onClick = { language = lang; prefs.language = lang },
                    label = { Text(lang) }
                )
            }
        }
        VoiceStyle.values().forEach { style ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                voiceStyle = style
                pitch = style.pitch
                speed = style.speed
                prefs.voiceStyle = style
                prefs.voicePitch = style.pitch
                prefs.voiceSpeed = style.speed
                onVoiceUpdated()
            }) {
                RadioButton(selected = voiceStyle == style, onClick = {
                    voiceStyle = style
                    pitch = style.pitch
                    speed = style.speed
                    prefs.voiceStyle = style
                    prefs.voicePitch = style.pitch
                    prefs.voiceSpeed = style.speed
                    onVoiceUpdated()
                })
                Text(style.displayName, color = Color.White)
            }
        }

        Box {
            OutlinedButton(onClick = { voiceDropdownOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text(selectedVoiceName.ifBlank { "Auto-select Device Voice (${availableVoices.size} found)" })
            }
            DropdownMenu(expanded = voiceDropdownOpen, onDismissRequest = { voiceDropdownOpen = false }) {
                availableVoices.forEach { voiceName ->
                    DropdownMenuItem(text = { Text(voiceName) }, onClick = {
                        selectedVoiceName = voiceName
                        prefs.selectedVoiceName = voiceName
                        voiceDropdownOpen = false
                        onVoiceUpdated()
                    })
                }
            }
        }

        Text("Pitch: ${String.format("%.2f", pitch)}", color = Color.White)
        Slider(value = pitch, onValueChange = { pitch = it; prefs.voicePitch = it }, valueRange = 0.6f..1.6f)
        Text("Speed: ${String.format("%.2f", speed)}", color = Color.White)
        Slider(value = speed, onValueChange = { speed = it; prefs.voiceSpeed = it }, valueRange = 0.6f..1.5f)
        Button(onClick = {
            onVoiceUpdated()
            voiceManager?.speak("Namaste $userTitle! Main MAYA hoon, aapki personal assistant.")
        }) { Text("Preview Voice") }

        HorizontalDivider(color = Color.DarkGray)
        Text("Anime Avatar Selection", color = Color(0xFF4CC9F0), fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(R.drawable.maya_avatar_purple, R.drawable.maya_avatar_blue, R.drawable.maya_avatar_rose).forEachIndexed { index, resId ->
                Image(
                    painter = painterResource(id = resId),
                    contentDescription = "Avatar $index",
                    modifier = Modifier.size(64.dp).clip(CircleShape)
                        .border(
                            if (avatarIndex == index) 3.dp else 1.dp,
                            if (avatarIndex == index) Color(0xFF4CC9F0) else Color.Gray,
                            CircleShape
                        )
                        .clickable { avatarIndex = index; prefs.avatarIndex = index }
                )
            }
        }

        HorizontalDivider(color = Color.DarkGray)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Background Mic Service (Android 14)", color = Color.White)
            Switch(checked = wakeEnabled, onCheckedChange = { enabled ->
                wakeEnabled = enabled
                prefs.wakeWordEnabled = enabled
                val serviceIntent = Intent(ctx, MayaListeningService::class.java)
                if (enabled) ContextCompat.startForegroundService(ctx, serviceIntent)
                else ctx.stopService(serviceIntent)
            })
        }

        HorizontalDivider(color = Color.DarkGray)
        Text("Emergency Contact", color = Color(0xFF4CC9F0), fontWeight = FontWeight.Bold)
        OutlinedTextField(value = emName, onValueChange = { emName = it; prefs.emergencyName = it }, label = { Text("Contact Name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = emPhone, onValueChange = { emPhone = it; prefs.emergencyPhone = it }, label = { Text("Phone Number") }, modifier = Modifier.fillMaxWidth())

        HorizontalDivider(color = Color.DarkGray)
        Text("Backup & Restore (API keys excluded)", color = Color(0xFF4CC9F0), fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val json = prefs.exportBackupJson()
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("MAYA Backup", json))
                Toast.makeText(ctx, "Backup JSON clipboard par copy ho gaya!", Toast.LENGTH_LONG).show()
            }) { Text("Export Backup") }
            OutlinedButton(onClick = { showImportDialog = true }) { Text("Import Backup") }
        }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Restore MAYA Backup JSON") },
            text = {
                OutlinedTextField(
                    value = importText,
                    onValueChange = { importText = it },
                    label = { Text("Paste Backup JSON here") },
                    modifier = Modifier.fillMaxWidth().height(160.dp)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val ok = prefs.importBackupJson(importText)
                    if (ok) {
                        onBackupRestored()
                        Toast.makeText(ctx, "Backup restored!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(ctx, "Invalid JSON format", Toast.LENGTH_SHORT).show()
                    }
                    showImportDialog = false
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { showImportDialog = false }) { Text("Cancel") } }
        )
    }
}
