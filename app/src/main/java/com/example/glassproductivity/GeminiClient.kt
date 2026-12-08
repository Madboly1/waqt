package com.example.glassproductivity

import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Gemini is primary; text requests fall back to Groq and then OpenRouter. */
object GeminiClient {
    data class MediaInput(val bytes: ByteArray, val mimeType: String, val label: String, val localPath: String? = null)
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
    const val FALLBACK_MODEL = "gemini-3.8-flash"
    const val GROQ_MODEL = "openai/gpt-oss-120b"
    const val OPENROUTER_MODEL = "openrouter/free"

    /** How many history entries reach the model: the app's conversation window plus the new turn. */
    private const val HISTORY_WINDOW = AssistantConversation.HISTORY_WINDOW + 4

    private data class Attempt(val provider: String, val result: Result<String>)
    private class HttpStatusException(val statusCode: Int, message: String) : Exception(message)

    fun generate(
        apiKey: String,
        model: String,
        systemPrompt: String,
        history: List<Pair<String, String>>,
        media: MediaInput? = null,
        groqApiKey: String = "",
        openRouterApiKey: String = "",
        callback: (Result<String>) -> Unit
    ) {
        val main = Handler(Looper.getMainLooper())
        thread(name = "waqt-ai-router") {
            val attempts = mutableListOf<Attempt>()
            val geminiKey = apiKey.trim()
            val groqKey = groqApiKey.trim()
            val routerKey = openRouterApiKey.trim()

            if (media != null) {
                if (geminiKey.isBlank()) {
                    attempts += Attempt("Gemini", Result.failure(IllegalStateException("Image and voice messages currently require a Gemini API key.")))
                } else {
                    val result = if (media.label == "voice") {
                        // Keep recorded voice on the same Gemini generateContent audio path
                        // that was used before the Interactions API switch.
                        var voiceResult: Result<String> = Result.failure(IllegalStateException("No Gemini voice model attempt was made"))
                        val voiceModels = listOf(
                            model.trim().ifBlank { DEFAULT_MODEL },
                            FALLBACK_MODEL,
                            "gemini-3.1-flash-lite"
                        ).distinct()
                        val voiceFailures = mutableListOf<String>()
                        android.util.Log.i("WAQT_VOICE", "Starting Gemini voice request: bytes=${media.bytes.size}, mime=${media.mimeType}, historyItems=${history.size}, models=${voiceModels.joinToString()}")
                        for (candidate in voiceModels) {
                            voiceResult = retryTransient {
                                callGemini(geminiKey, candidate, systemPrompt, history, media)
                            }
                            if (voiceResult.isSuccess) {
                                android.util.Log.i("WAQT_VOICE", "Voice request succeeded with model=$candidate")
                                break
                            }
                            val error = voiceResult.exceptionOrNull()
                            val detail = error?.message?.takeIf { it.isNotBlank() }
                                ?: error?.javaClass?.simpleName
                                ?: "Unknown throwable"
                            voiceFailures += "$candidate: $detail"
                            android.util.Log.e("WAQT_VOICE", "Voice request failed with model=$candidate: $detail", error)
                            if (!shouldTryNextGeminiModel(error)) break
                        }
                        if (voiceResult.isFailure && voiceFailures.isNotEmpty()) {
                            voiceResult = Result.failure(Exception("Gemini voice attempts: " + voiceFailures.joinToString(" | "), voiceResult.exceptionOrNull()))
                        }
                        voiceResult
                    } else {
                        var imageResult: Result<String> = Result.failure(IllegalStateException("No Gemini model attempt was made"))
                        for (candidate in listOf(model.trim().ifBlank { DEFAULT_MODEL }, FALLBACK_MODEL).distinct()) {
                            imageResult = retryTransient { callGemini(geminiKey, candidate, systemPrompt, history, media) }
                            if (imageResult.isSuccess || !shouldTryNextGeminiModel(imageResult.exceptionOrNull())) break
                        }
                        imageResult
                    }
                    // Media requests (especially voice) are Gemini-only. Never route them to
                    // Groq/OpenRouter, even if a transport error occurs.
                    val mediaResult = if (result.isFailure) {
                        val error = result.exceptionOrNull()
                        Result.failure<String>(Exception(
                            "Gemini: ${error?.message?.takeIf { it.isNotBlank() } ?: error?.javaClass?.simpleName ?: "unknown error"}",
                            error
                        ))
                    } else result
                    main.post { callback(mediaResult) }
                    return@thread
                }
            } else {
                if (geminiKey.isNotBlank()) {
                    // One fast primary-model attempt for text. If it fails, fall back to
                    // Groq/OpenRouter instead of waiting through a second Gemini model.
                    val result = callGemini(
                        geminiKey, model.trim().ifBlank { DEFAULT_MODEL },
                        systemPrompt, history, null
                    )
                    attempts += Attempt("Gemini", result)
                    if (result.isSuccess) {
                        main.post { callback(result) }
                        return@thread
                    }
                }
                if (groqKey.isNotBlank()) {
                    val result = retryTransient { callOpenAiCompatible(
                        "https://api.groq.com/openai/v1/chat/completions", groqKey,
                        GROQ_MODEL, systemPrompt, history, "Groq"
                    ) }
                    attempts += Attempt("Groq", result)
                    if (result.isSuccess) {
                        main.post { callback(result) }
                        return@thread
                    }
                }
                if (routerKey.isNotBlank()) {
                    val result = retryTransient { callOpenAiCompatible(
                        "https://openrouter.ai/api/v1/chat/completions", routerKey,
                        OPENROUTER_MODEL, systemPrompt, history, "OpenRouter"
                    ) }
                    attempts += Attempt("OpenRouter", result)
                    if (result.isSuccess) {
                        main.post { callback(result) }
                        return@thread
                    }
                }
            }

            val details = attempts.joinToString(" | ") {
                val error = it.result.exceptionOrNull()
                "${it.provider}: ${error?.message?.takeIf { message -> message.isNotBlank() } ?: error?.javaClass?.simpleName ?: "unknown error"}"
            }.ifBlank { "No provider API key is configured." }
            main.post { callback(Result.failure(Exception(details))) }
        }
    }


    /**
     * Voice notes use Gemini's documented Interactions audio input schema.
     * This is separate from the Live API and keeps the existing one-shot voice-message flow.
     */
    private fun callGeminiAudio(
        apiKey: String,
        systemPrompt: String,
        history: List<Pair<String, String>>,
        media: MediaInput
    ): Result<String> {
        var connection: HttpURLConnection? = null
        return try {
            require(apiKey.isNotBlank()) { "Gemini API key is empty" }
            require(media.bytes.isNotEmpty()) { "Voice recording is empty" }
            val input = JSONArray()
            history.takeLast(HISTORY_WINDOW).forEach { (role, message) ->
                if (message.isNotBlank()) {
                    val speaker = if (role == "model") "المساعد" else "المستخدم"
                    input.put(JSONObject().put("type", "text").put("text", "$speaker: $message"))
                }
            }
            input.put(JSONObject()
                .put("type", "audio")
                .put("data", Base64.encodeToString(media.bytes, Base64.NO_WRAP))
                .put("mime_type", if (media.mimeType == "audio/mp4") "audio/m4a" else media.mimeType))
            val body = JSONObject()
                .put("model", "gemini-3.8-flash")
                .put("system_instruction", systemPrompt)
                .put("input", input)
                .put("store", false)
            connection = (URL("https://generativelanguage.googleapis.com/v1beta/interactions")
                .openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20000
                readTimeout = 90000
                doOutput = true
                useCaches = false
                instanceFollowRedirects = true
                setRequestProperty("Connection", "close")
                setRequestProperty("User-Agent", "WAQT-Android/5.6.30")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("x-goog-api-key", apiKey)
            }
            val payload = body.toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val status = connection.responseCode
            val response = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (media?.label == "voice") {
                android.util.Log.i("WAQT_VOICE", "Gemini audio endpoint HTTP $status, audioBytes=${media.bytes.size}, mime=${media.mimeType}, responseChars=${response.length}")
            }
            if (status !in 200..299) {
                val detail = try {
                    val error = JSONObject(response).optJSONObject("error")
                    error?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: error?.optString("status")?.takeIf { it.isNotBlank() }
                        ?: response.take(500)
                } catch (_: Exception) { response.take(500) }
                Result.failure(Exception("Gemini audio HTTP $status: $detail"))
            } else {
                val root = JSONObject(response)
                val directText = root.optString("output_text").takeIf { it.isNotBlank() }
                val output = StringBuilder()
                if (directText != null) {
                    output.append(directText)
                } else {
                    val steps = root.optJSONArray("steps")
                    if (steps != null) {
                        for (i in 0 until steps.length()) {
                            val step = steps.optJSONObject(i) ?: continue
                            if (step.optString("type") != "model_output") continue
                            val content = step.optJSONArray("content") ?: continue
                            for (j in 0 until content.length()) {
                                val part = content.optJSONObject(j) ?: continue
                                if (part.optString("type") == "text") output.append(part.optString("text"))
                            }
                        }
                    }
                    if (output.isBlank()) {
                        val legacy = root.optJSONArray("outputs")
                        if (legacy != null) for (i in 0 until legacy.length()) {
                            val part = legacy.optJSONObject(i) ?: continue
                            if (part.optString("type") == "text") output.append(part.optString("text"))
                        }
                    }
                }
                val answer = output.toString().trim()
                if (answer.isNotBlank()) Result.success(answer)
                else {
                    val statusText = root.optString("status")
                    Result.failure(Exception("Gemini audio returned no text (status=${statusText.ifBlank { "unknown" }}): ${response.take(350)}"))
                }
            }
        } catch (e: Exception) {
            Result.failure(Exception("Gemini audio ${e.javaClass.simpleName}: ${e.message?.takeIf { it.isNotBlank() } ?: "no exception details"}", e))
        } finally {
            connection?.disconnect()
        }
    }
    /** Retry transient transport failures, including OkHttp's "unexpected end of stream". */
    private fun retryTransient(request: () -> Result<String>): Result<String> {
        var result = request()
        repeat(2) { retryIndex ->
            if (!isTransportRetryable(result.exceptionOrNull())) return result
            try {
                Thread.sleep(if (retryIndex == 0) 800L else 1600L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return result
            }
            result = request()
        }
        return result
    }

    private fun isTransportRetryable(error: Throwable?): Boolean {
        var cause = error
        while (cause != null) {
            if (cause is java.io.IOException) return true
            cause = cause.cause
        }
        return false
    }

    private fun shouldTryNextGeminiModel(error: Throwable?): Boolean {
        var cause = error
        while (cause != null) {
            if (cause is HttpStatusException) return cause.statusCode == 404
            cause = cause.cause
        }
        return false
    }

    private fun callGemini(
        apiKey: String, model: String, systemPrompt: String,
        history: List<Pair<String, String>>, media: MediaInput?
    ): Result<String> {
        var connection: HttpURLConnection? = null
        return try {
            require(apiKey.isNotBlank()) { "Gemini API key is empty" }
            val contents = JSONArray()
            val recent = history.takeLast(HISTORY_WINDOW)
            recent.forEachIndexed { index, (role, message) ->
                if (message.isNotBlank()) {
                    val parts = JSONArray().put(JSONObject().put("text", message))
                    if (media != null && index == recent.lastIndex && role != "model") {
                        parts.put(JSONObject().put("inlineData", JSONObject()
                            .put("mimeType", media.mimeType)
                            .put("data", Base64.encodeToString(media.bytes, Base64.NO_WRAP))))
                    }
                    contents.put(JSONObject().put("role", if (role == "model") "model" else "user").put("parts", parts))
                }
            }
            if (contents.length() == 0) return Result.failure(IllegalArgumentException("No message to send"))
            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                .put("contents", contents)
                .put("generationConfig", JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("temperature", 0.55).put("topP", 0.9).put("maxOutputTokens", if (media?.label == "voice") 900 else 1100))

            connection = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 15000; readTimeout = if (media?.label == "voice") 120000 else 30000
                doOutput = true; useCaches = false
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "WAQT-Android/5.6.27")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("x-goog-api-key", apiKey)
            }
            val payload = body.toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val status = connection.responseCode
            val response = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = try {
                    JSONObject(response).optJSONObject("error")?.optString("message")
                        ?.takeIf { it.isNotBlank() } ?: response.take(240)
                } catch (_: Exception) { response.take(240) }
                Result.failure(HttpStatusException(status, "HTTP $status: $detail"))
            } else {
                val root = JSONObject(response)
                val candidate = root.optJSONArray("candidates")?.optJSONObject(0)
                val parts = candidate?.optJSONObject("content")?.optJSONArray("parts")
                val answer = buildString {
                    if (parts != null) for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.optString("text").orEmpty())
                }.trim()
                if (answer.isNotBlank()) Result.success(answer) else {
                    val reason = candidate?.optString("finishReason").orEmpty()
                    val blocked = root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                    val detail = when {
                        blocked.isNotBlank() -> "Gemini blocked the voice prompt: $blocked"
                        reason.isNotBlank() -> "Gemini returned no text; finishReason=$reason"
                        else -> "Gemini returned HTTP 200 without candidate text (responseChars=${response.length})"
                    }
                    if (media?.label == "voice") android.util.Log.e("WAQT_VOICE", detail)
                    Result.failure(Exception(detail))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    private fun callOpenAiCompatible(
        endpoint: String, apiKey: String, model: String, systemPrompt: String,
        history: List<Pair<String, String>>, provider: String
    ): Result<String> {
        var connection: HttpURLConnection? = null
        return try {
            require(apiKey.isNotBlank()) { "$provider API key is empty" }
            val messages = JSONArray().put(JSONObject().put("role", "system").put("content", systemPrompt))
            history.takeLast(HISTORY_WINDOW).forEach { (role, content) ->
                if (content.isNotBlank()) messages.put(JSONObject()
                    .put("role", if (role == "model") "assistant" else "user")
                    .put("content", content))
            }
            val body = JSONObject().put("model", model).put("messages", messages)
                .put("temperature", 0.55).put("max_tokens", 1600)
                .put("response_format", JSONObject().put("type", "json_object"))
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 45000
                doOutput = true; useCaches = false
                instanceFollowRedirects = true
                setRequestProperty("Connection", "close")
                setRequestProperty("User-Agent", "WAQT-Android/5.6.27")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
                if (provider == "OpenRouter") {
                    setRequestProperty("HTTP-Referer", "https://github.com/Madboly1/waqt")
                    setRequestProperty("X-Title", "WAQT")
                }
            }
            val payload = body.toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val status = connection.responseCode
            val response = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = try {
                    JSONObject(response).optJSONObject("error")?.optString("message")
                        ?.takeIf { it.isNotBlank() } ?: response.take(240)
                } catch (_: Exception) { response.take(240) }
                Result.failure(HttpStatusException(status, "HTTP $status: $detail"))
            } else {
                val message = JSONObject(response).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                val content = when (val raw = message?.opt("content")) {
                    is String -> raw
                    is JSONArray -> buildString {
                        for (i in 0 until raw.length()) append(raw.optJSONObject(i)?.optString("text").orEmpty())
                    }
                    else -> ""
                }.trim()
                if (content.isBlank()) Result.failure(Exception("$provider returned an empty response"))
                else Result.success(content)
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }
}
