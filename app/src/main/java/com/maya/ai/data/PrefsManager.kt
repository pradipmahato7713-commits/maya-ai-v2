package com.maya.ai.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject

enum class AiProvider(val displayName: String, val defaultModel: String, val defaultEndpoint: String) {
    GEMINI("Google Gemini", "gemini-2.0-flash", "https://generativelanguage.googleapis.com/v1beta/models"),
    OPENAI("ChatGPT / OpenAI", "gpt-4o-mini", "https://api.openai.com/v1/chat/completions"),
    DEEPSEEK("DeepSeek", "deepseek-chat", "https://api.deepseek.com/v1/chat/completions"),
    GROQ("Groq", "llama-3.1-8b-instant", "https://api.groq.com/openai/v1/chat/completions"),
    CUSTOM("Custom OpenAI-Compatible", "gpt-3.5-turbo", "https://your-endpoint.com/v1/chat/completions")
}

enum class VoiceStyle(val displayName: String, val pitch: Float, val speed: Float) {
    SWEET_CUTE("Sweet & Cute", 1.25f, 1.02f),
    NATURAL_INDIAN("Natural Indian Female", 1.05f, 0.96f),
    SOFT_GENTLE("Soft & Gentle", 0.95f, 0.88f),
    ENERGETIC_SMART("Energetic & Smart", 1.15f, 1.10f)
}

enum class Wallpaper3D(val displayName: String) {
    NEON_GALAXY("3D Neon Galaxy"),
    CYBER_GRID("3D Cyber Grid"),
    AURORA_WAVES("3D Aurora Waves")
}

data class ReminderItem(
    val id: Int,
    val title: String,
    val message: String,
    val hour: Int,
    val minute: Int,
    val enabled: Boolean,
    val daysMask: String = "1,2,3,4,5,6,7"
)

data class MoodEntry(val timestamp: Long, val mood: String, val note: String)
data class ChatMessage(
    val isUser: Boolean,
    val text: String,
    val failed: Boolean = false,
    val retryPrompt: String = ""
)

class PrefsManager(context: Context) {
    var usingEncryptedStorage: Boolean = true
        private set

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "maya_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        usingEncryptedStorage = false
        context.getSharedPreferences("maya_private_fallback_prefs", Context.MODE_PRIVATE)
    }

    var selectedProvider: AiProvider
        get() = AiProvider.values().firstOrNull {
            it.name == prefs.getString("provider", AiProvider.GEMINI.name)
        } ?: AiProvider.GEMINI
        set(value) = prefs.edit().putString("provider", value.name).apply()

    fun getApiKey(provider: AiProvider): String = prefs.getString("key_${provider.name}", "") ?: ""
    fun setApiKey(provider: AiProvider, key: String) =
        prefs.edit().putString("key_${provider.name}", key.trim()).apply()

    fun getModel(provider: AiProvider): String =
        prefs.getString("model_${provider.name}", provider.defaultModel)
            ?.ifBlank { provider.defaultModel }
            ?: provider.defaultModel

    fun setModel(provider: AiProvider, model: String) =
        prefs.edit().putString("model_${provider.name}", model.trim()).apply()

    fun getEndpoint(provider: AiProvider): String =
        prefs.getString("endpoint_${provider.name}", provider.defaultEndpoint)
            ?.ifBlank { provider.defaultEndpoint }
            ?: provider.defaultEndpoint

    fun setEndpoint(provider: AiProvider, endpoint: String) =
        prefs.edit().putString("endpoint_${provider.name}", endpoint.trim()).apply()

    var backendUrl: String
        get() = prefs.getString("backend_url", "") ?: ""
        set(value) = prefs.edit().putString("backend_url", value.trim()).apply()

    var userTitle: String
        get() = prefs.getString("user_title", "Boss") ?: "Boss"
        set(value) = prefs.edit().putString("user_title", value.trim().ifBlank { "Boss" }).apply()

    var wallpaper3D: Wallpaper3D
        get() = Wallpaper3D.values().firstOrNull {
            it.name == prefs.getString("wallpaper_3d", Wallpaper3D.NEON_GALAXY.name)
        } ?: Wallpaper3D.NEON_GALAXY
        set(value) = prefs.edit().putString("wallpaper_3d", value.name).apply()

    var language: String
        get() = prefs.getString("language", "Hinglish") ?: "Hinglish"
        set(value) = prefs.edit().putString("language", value).apply()

    var voiceStyle: VoiceStyle
        get() = VoiceStyle.values().firstOrNull {
            it.name == prefs.getString("voice_style", VoiceStyle.NATURAL_INDIAN.name)
        } ?: VoiceStyle.NATURAL_INDIAN
        set(value) = prefs.edit().putString("voice_style", value.name).apply()

    var voicePitch: Float
        get() = prefs.getFloat("voice_pitch", 1.05f)
        set(value) = prefs.edit().putFloat("voice_pitch", value).apply()

    var voiceSpeed: Float
        get() = prefs.getFloat("voice_speed", 0.96f)
        set(value) = prefs.edit().putFloat("voice_speed", value).apply()

    var selectedVoiceName: String
        get() = prefs.getString("tts_voice_name", "") ?: ""
        set(value) = prefs.edit().putString("tts_voice_name", value).apply()

    var avatarIndex: Int
        get() = prefs.getInt("avatar_index", 0)
        set(value) = prefs.edit().putInt("avatar_index", value).apply()

    var wakeWordEnabled: Boolean
        get() = prefs.getBoolean("wake_word_enabled", false)
        set(value) = prefs.edit().putBoolean("wake_word_enabled", value).apply()

    var emergencyName: String
        get() = prefs.getString("emergency_name", "") ?: ""
        set(value) = prefs.edit().putString("emergency_name", value.trim()).apply()

    var emergencyPhone: String
        get() = prefs.getString("emergency_phone", "") ?: ""
        set(value) = prefs.edit().putString("emergency_phone", value.trim()).apply()

    var personalCareEnabled: Boolean
        get() = prefs.getBoolean("personal_care_enabled", true)
        set(value) = prefs.edit().putBoolean("personal_care_enabled", value).apply()

    fun getReminders(): List<ReminderItem> {
        val raw = prefs.getString("reminders_json", null) ?: return defaultReminders()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ReminderItem(
                    id = o.getInt("id"),
                    title = o.getString("title"),
                    message = o.getString("message"),
                    hour = o.getInt("hour"),
                    minute = o.getInt("minute"),
                    enabled = o.getBoolean("enabled"),
                    daysMask = o.optString("daysMask", "1,2,3,4,5,6,7")
                )
            }
        } catch (_: Exception) {
            defaultReminders()
        }
    }

    fun saveReminders(list: List<ReminderItem>) {
        val arr = JSONArray()
        list.forEach { reminder ->
            arr.put(JSONObject().apply {
                put("id", reminder.id)
                put("title", reminder.title)
                put("message", reminder.message)
                put("hour", reminder.hour)
                put("minute", reminder.minute)
                put("enabled", reminder.enabled)
                put("daysMask", reminder.daysMask)
            })
        }
        prefs.edit().putString("reminders_json", arr.toString()).apply()
    }

    private fun defaultReminders(): List<ReminderItem> = listOf(
        ReminderItem(1, "Morning Greeting", "Good morning! Aaj ka din aapke liye shubh aur peaceful ho.", 7, 30, true),
        ReminderItem(2, "Water Reminder", "Paani pi lijiye, hydrated rehna zaroori hai.", 10, 30, true),
        ReminderItem(3, "Breakfast Reminder", "Nashta kar lijiye, energy bani rahegi.", 8, 30, true),
        ReminderItem(4, "Lunch Reminder", "Lunch ka time ho gaya hai, aaram se khana khaiye.", 13, 30, true),
        ReminderItem(5, "Rest Reminder", "Thoda break le lijiye aur aankhon ko aaram dijiye.", 16, 30, false),
        ReminderItem(6, "Dinner Reminder", "Dinner ka time ho gaya hai.", 20, 30, true),
        ReminderItem(7, "Medicine Reminder", "Apni scheduled medicine check kar lijiye.", 21, 0, false),
        ReminderItem(8, "Bedtime Reminder", "Good night! Ab phone side rakhein aur achhi neend lein.", 22, 30, true)
    )

    fun getMoodHistory(): List<MoodEntry> {
        val raw = prefs.getString("mood_history", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                MoodEntry(o.getLong("ts"), o.getString("mood"), o.optString("note", ""))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addMood(mood: String, note: String = "") {
        val arr = JSONArray()
        arr.put(JSONObject().apply {
            put("ts", System.currentTimeMillis())
            put("mood", mood)
            put("note", note)
        })
        getMoodHistory().take(49).forEach { entry ->
            arr.put(JSONObject().apply {
                put("ts", entry.timestamp)
                put("mood", entry.mood)
                put("note", entry.note)
            })
        }
        prefs.edit().putString("mood_history", arr.toString()).apply()
    }

    fun clearMoodHistory() = prefs.edit().putString("mood_history", "[]").apply()

    fun getChatHistory(): List<ChatMessage> {
        val raw = prefs.getString("chat_history", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ChatMessage(
                    o.getBoolean("u"),
                    o.getString("t"),
                    o.optBoolean("f", false),
                    o.optString("r", "")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveChatHistory(messages: List<ChatMessage>) {
        val arr = JSONArray()
        messages.takeLast(60).forEach { message ->
            arr.put(JSONObject().apply {
                put("u", message.isUser)
                put("t", message.text)
                put("f", message.failed)
                put("r", message.retryPrompt)
            })
        }
        prefs.edit().putString("chat_history", arr.toString()).apply()
    }

    fun clearChatHistory() = prefs.edit().putString("chat_history", "[]").apply()

    fun exportBackupJson(): String = JSONObject().apply {
        put("provider", selectedProvider.name)
        put("language", language)
        put("user_title", userTitle)
        put("wallpaper_3d", wallpaper3D.name)
        put("voice_style", voiceStyle.name)
        put("voice_pitch", voicePitch.toDouble())
        put("voice_speed", voiceSpeed.toDouble())
        put("avatar_index", avatarIndex)
        put("emergency_name", emergencyName)
        put("emergency_phone", emergencyPhone)
        put("reminders_json", prefs.getString("reminders_json", "[]"))
        put("mood_history", prefs.getString("mood_history", "[]"))
        put("chat_history", prefs.getString("chat_history", "[]"))
    }.toString(2)

    fun importBackupJson(rawJson: String): Boolean = try {
        val o = JSONObject(rawJson)
        val editor = prefs.edit()
        if (o.has("provider")) editor.putString("provider", o.getString("provider"))
        if (o.has("language")) editor.putString("language", o.getString("language"))
        if (o.has("user_title")) editor.putString("user_title", o.getString("user_title"))
        if (o.has("wallpaper_3d")) editor.putString("wallpaper_3d", o.getString("wallpaper_3d"))
        if (o.has("voice_style")) editor.putString("voice_style", o.getString("voice_style"))
        if (o.has("voice_pitch")) editor.putFloat("voice_pitch", o.getDouble("voice_pitch").toFloat())
        if (o.has("voice_speed")) editor.putFloat("voice_speed", o.getDouble("voice_speed").toFloat())
        if (o.has("avatar_index")) editor.putInt("avatar_index", o.getInt("avatar_index"))
        if (o.has("emergency_name")) editor.putString("emergency_name", o.getString("emergency_name"))
        if (o.has("emergency_phone")) editor.putString("emergency_phone", o.getString("emergency_phone"))
        if (o.has("reminders_json")) editor.putString("reminders_json", o.getString("reminders_json"))
        if (o.has("mood_history")) editor.putString("mood_history", o.getString("mood_history"))
        if (o.has("chat_history")) editor.putString("chat_history", o.getString("chat_history"))
        editor.apply()
        true
    } catch (_: Exception) {
        false
    }
}
