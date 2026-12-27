package com.maya.ai.ai

import com.maya.ai.data.AiProvider
import com.maya.ai.data.PrefsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object AiClient {
    suspend fun ask(
        prefs: PrefsManager,
        prompt: String,
        providerOverride: AiProvider? = null,
        bypassBackend: Boolean = false,
        imageBase64: String? = null,
        imageMimeType: String = "image/jpeg"
    ): Result<String> = withContext(Dispatchers.IO) {
        val provider = providerOverride ?: prefs.selectedProvider
        val backendUrl = prefs.backendUrl.trim()
        val lang = prefs.language
        val systemInstruction = "You are MAYA, a warm, helpful, polite female personal Android assistant. " +
            "Reply naturally in $lang. Keep answers concise for voice output. Never claim to diagnose medical or mental health conditions."

        if (!bypassBackend && backendUrl.isNotBlank()) {
            return@withContext try {
                val body = JSONObject().apply {
                    put("provider", provider.name)
                    put("model", prefs.getModel(provider))
                    put("prompt", prompt)
                    put("system", systemInstruction)
                    put("language", lang)
                    if (!imageBase64.isNullOrBlank()) {
                        put("image_base64", imageBase64)
                        put("image_mime", imageMimeType)
                    }
                }
                val response = postJson(backendUrl, body.toString(), emptyMap())
                val json = JSONObject(response)
                val text = when {
                    json.has("reply") -> json.getString("reply")
                    json.has("response") -> json.getString("response")
                    json.has("text") -> json.getString("text")
                    else -> response
                }
                Result.success(text.trim())
            } catch (e: Exception) {
                Result.failure(Exception("Backend Error: ${e.message}"))
            }
        }

        val apiKey = prefs.getApiKey(provider)
        val model = prefs.getModel(provider)
        val endpoint = prefs.getEndpoint(provider)

        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                Exception("${provider.displayName} API key empty hai. Settings mein jaakar key add karein.")
            )
        }

        try {
            if (provider == AiProvider.GEMINI) {
                val urlStr = "${endpoint.trimEnd('/')}/$model:generateContent?key=$apiKey"
                val parts = JSONArray().put(JSONObject().put("text", prompt))
                if (!imageBase64.isNullOrBlank()) {
                    parts.put(JSONObject().put("inline_data", JSONObject().apply {
                        put("mime_type", imageMimeType)
                        put("data", imageBase64)
                    }))
                }
                val body = JSONObject().apply {
                    put(
                        "system_instruction",
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", systemInstruction))
                        )
                    )
                    put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                }
                val response = postJson(urlStr, body.toString(), emptyMap())
                val text = JSONObject(response)
                    .getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                    .getString("text")
                Result.success(text.trim())
            } else {
                val userContent: Any = if (!imageBase64.isNullOrBlank()) {
                    JSONArray().apply {
                        put(JSONObject().put("type", "text").put("text", prompt))
                        put(
                            JSONObject().put("type", "image_url").put(
                                "image_url",
                                JSONObject().put("url", "data:$imageMimeType;base64,$imageBase64")
                            )
                        )
                    }
                } else {
                    prompt
                }
                val body = JSONObject().apply {
                    put("model", model)
                    put("messages", JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", systemInstruction))
                        put(JSONObject().put("role", "user").put("content", userContent))
                    })
                }
                val response = postJson(
                    endpoint,
                    body.toString(),
                    mapOf("Authorization" to "Bearer $apiKey")
                )
                val text = JSONObject(response)
                    .getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content")
                Result.success(text.trim())
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun testConnection(prefs: PrefsManager, provider: AiProvider): Result<String> =
        ask(prefs, "Reply with OK only.", provider, bypassBackend = prefs.backendUrl.isBlank())

    private fun postJson(urlStr: String, jsonBody: String, headers: Map<String, String>): String {
        val connection = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 35_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            headers.forEach { (key, value) -> setRequestProperty(key, value) }
        }
        OutputStreamWriter(connection.outputStream).use { it.write(jsonBody) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = BufferedReader(InputStreamReader(stream)).use { it.readText() }
        connection.disconnect()
        if (code !in 200..299) throw Exception("HTTP $code: ${text.take(240)}")
        return text
    }
}
