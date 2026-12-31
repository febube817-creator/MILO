/**
 * AiClient.kt
 *
 * Milo's AI brain. Tries each provider you've added a key for, in order
 * (Groq -> OpenRouter -> Gemini), and only falls back to the next one if
 * the current one fails or rate-limits. That way one provider having a
 * bad day never shows up as a raw error like the old "brain 503" — it
 * just quietly tries the next brain.
 *
 * Keys are never hardcoded here (see ApiKeys.kt) — add them from Milo's
 * "Add AI keys" screen. Get free keys at:
 *   Groq:       https://console.groq.com/keys
 *   OpenRouter: https://openrouter.ai/keys
 *   Gemini:     https://aistudio.google.com/apikey
 */

package com.milo.app

import android.content.Context
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

object AiClient {

    private const val GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"
    private const val GROQ_MODEL = "llama-3.3-70b-versatile"

    private const val OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions"
    private const val OPENROUTER_MODEL = "meta-llama/llama-3.3-70b-instruct:free"

    private const val GEMINI_MODEL = "gemini-2.0-flash"
    private val GEMINI_URL =
        "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent"

    private const val SYSTEM_PROMPT =
        "You are Milo, a witty, helpful voice assistant living on the user's " +
        "phone. Keep replies short and conversational, like you're talking out " +
        "loud, not writing an essay."

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    /**
     * Ask the AI something. `callback` always fires with a safe-to-show
     * reply — even on failure it's a friendly message, never a raw error
     * code — plus the underlying error if there was one.
     *
     * IMPORTANT: callback runs on a background thread (OkHttp's dispatcher).
     * Anything that touches a View or TTS from inside it must be posted
     * back to the main thread by the caller.
     */
    fun ask(context: Context, userText: String, callback: (String, Throwable?) -> Unit) {
        val appContext = context.applicationContext

        val groqKey = ApiKeys.getGroqKey(appContext)
        val openRouterKey = ApiKeys.getOpenRouterKey(appContext)
        val geminiKey = ApiKeys.getGeminiKey(appContext)

        if (groqKey.isBlank() && openRouterKey.isBlank() && geminiKey.isBlank()) {
            callback(
                "I don't have an AI key yet — open Milo and tap \"Add AI keys\" " +
                "to paste a free one in, then ask me again.",
                null
            )
            return
        }

        // Build the chain of providers that actually have a key, in
        // preferred order, and try them one after another.
        val providers = mutableListOf<(String, (String?, Throwable?) -> Unit) -> Unit>()
        if (groqKey.isNotBlank()) providers.add { text, cb -> callGroq(groqKey, text, cb) }
        if (openRouterKey.isNotBlank()) providers.add { text, cb -> callOpenRouter(openRouterKey, text, cb) }
        if (geminiKey.isNotBlank()) providers.add { text, cb -> callGemini(geminiKey, text, cb) }

        tryProviders(providers, 0, userText, null, callback)
    }

    private fun tryProviders(
        providers: List<(String, (String?, Throwable?) -> Unit) -> Unit>,
        index: Int,
        userText: String,
        lastError: Throwable?,
        callback: (String, Throwable?) -> Unit
    ) {
        if (index >= providers.size) {
            callback(
                "My brain's a bit swamped right now — give me a few seconds " +
                "and try that again.",
                lastError
            )
            return
        }
        providers[index].invoke(userText) { reply, error ->
            if (error == null && reply != null) {
                callback(reply, null)
            } else {
                tryProviders(providers, index + 1, userText, error ?: lastError, callback)
            }
        }
    }

    // ---- PROVIDERS ----------------------------------------------------

    private fun callGroq(apiKey: String, userText: String, callback: (String?, Throwable?) -> Unit) {
        callOpenAiCompatible(
            url = GROQ_URL,
            apiKey = apiKey,
            model = GROQ_MODEL,
            userText = userText,
            callback = callback
        )
    }

    private fun callOpenRouter(apiKey: String, userText: String, callback: (String?, Throwable?) -> Unit) {
        callOpenAiCompatible(
            url = OPENROUTER_URL,
            apiKey = apiKey,
            model = OPENROUTER_MODEL,
            userText = userText,
            callback = callback,
            extraHeaders = mapOf(
                "HTTP-Referer" to "https://milo-app.local",
                "X-Title" to "Milo"
            )
        )
    }

    /** Both Groq and OpenRouter speak the same OpenAI-style chat completions API. */
    private fun callOpenAiCompatible(
        url: String,
        apiKey: String,
        model: String,
        userText: String,
        callback: (String?, Throwable?) -> Unit,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
            put(JSONObject().put("role", "user").put("content", userText))
        }

        val body = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.7)
            put("max_tokens", 300)
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(RequestBody.create(JSON_MEDIA, body.toString()))

        extraHeaders.forEach { (k, v) -> requestBuilder.addHeader(k, v) }

        client.newCall(requestBuilder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                callback(null, e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (!res.isSuccessful) {
                        callback(null, IOException("Provider returned HTTP ${res.code}"))
                        return
                    }
                    try {
                        val responseBody = res.body?.string()
                        val json = JSONObject(responseBody ?: "{}")
                        val reply = json
                            .getJSONArray("choices")
                            .getJSONObject(0)
                            .getJSONObject("message")
                            .getString("content")
                            .trim()
                        callback(reply, null)
                    } catch (e: Exception) {
                        callback(null, e)
                    }
                }
            }
        })
    }

    /** Gemini's API shape is different from the OpenAI-style ones above. */
    private fun callGemini(apiKey: String, userText: String, callback: (String?, Throwable?) -> Unit) {
        val body = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT)))
            })
            put("contents", JSONArray().put(
                JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", userText)))
                }
            ))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.7)
                put("maxOutputTokens", 300)
            })
        }

        val request = Request.Builder()
            .url("$GEMINI_URL?key=$apiKey")
            .addHeader("Content-Type", "application/json")
            .post(RequestBody.create(JSON_MEDIA, body.toString()))
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                callback(null, e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (!res.isSuccessful) {
                        callback(null, IOException("Provider returned HTTP ${res.code}"))
                        return
                    }
                    try {
                        val responseBody = res.body?.string()
                        val json = JSONObject(responseBody ?: "{}")
                        val reply = json
                            .getJSONArray("candidates")
                            .getJSONObject(0)
                            .getJSONObject("content")
                            .getJSONArray("parts")
                            .getJSONObject(0)
                            .getString("text")
                            .trim()
                        callback(reply, null)
                    } catch (e: Exception) {
                        callback(null, e)
                    }
                }
            }
        })
    }
}
