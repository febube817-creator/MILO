/**
 * AiClient.kt
 *
 * Drop-in AI brain for your Dexter-clone Android app.
 * Tries Groq first (fast, generous free tier). If Groq fails or rate-limits,
 * it automatically falls back to OpenRouter's free models instead of
 * showing a raw error like "brain 503" to the user.
 *
 * SETUP:
 * 1. Add to app/build.gradle (Module):
 *      implementation("com.squareup.okhttp3:okhttp:4.12.0")
 *      implementation("org.json:json:20231013")
 *
 * 2. Add internet permission in AndroidManifest.xml:
 *      <uses-permission android:name="android.permission.INTERNET" />
 *
 * 3. Get your free keys:
 *      Groq:       https://console.groq.com/keys
 *      OpenRouter: https://openrouter.ai/keys
 *
 * 4. Replace the placeholder keys below (better: load them from
 *    BuildConfig / encrypted shared prefs instead of hardcoding).
 *
 * 5. Call it like:
 *      AiClient.ask("Open YouTube") { reply, error ->
 *          if (error != null) {
 *              // show reply anyway — it's a friendly fallback message
 *          }
 *          runOnUiThread { dexterBubble.text = reply }
 *      }
 */

package com.milo.app

import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.MediaType.Companion.toMediaType
import java.io.IOException
import java.util.concurrent.TimeUnit

object AiClient {

    // ---- CONFIG ---------------------------------------------------------

    private const val GROQ_API_KEY = "YOUR_GROQ_KEY_HERE"
    private const val GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"
    private const val GROQ_MODEL = "llama-3.3-70b-versatile" // smarter, ~1k req/day
    // Swap to "llama-3.1-8b-instant" if you want higher daily limits and don't
    // need the smartest replies for routine commands.

    private const val OPENROUTER_API_KEY = "YOUR_OPENROUTER_KEY_HERE"
    private const val OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions"
    // Any of OpenRouter's ":free" models work here. This one is solid for
    // general assistant chat:
    private const val OPENROUTER_MODEL = "meta-llama/llama-3.3-70b-instruct:free"

    private const val SYSTEM_PROMPT =
        "You are Milo, a witty, helpful voice assistant living on the user's " +
        "phone. Keep replies short and conversational, like you're talking out " +
        "loud, not writing an essay."

    // ---- CLIENT -----------------------------------------------------------

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    /**
     * Ask the AI something. Calls back on a background thread with
     * (replyText, errorOrNull). replyText is always safe to show the user —
     * even on failure it's a friendly message, never a raw error code.
     */
    fun ask(userText: String, callback: (String, Throwable?) -> Unit) {
        callGroq(userText) { reply, error ->
            if (error == null && reply != null) {
                callback(reply, null)
            } else {
                // Groq failed (rate-limited, down, or overloaded) — fall back.
                callOpenRouter(userText) { fallbackReply, fallbackError ->
                    if (fallbackError == null && fallbackReply != null) {
                        callback(fallbackReply, null)
                    } else {
                        // Both brains failed — still give the user something
                        // sane instead of an error code.
                        callback(
                            "My brain's a bit swamped right now — give me a " +
                            "few seconds and try that again.",
                            fallbackError ?: error
                        )
                    }
                }
            }
        }
    }

    // ---- PROVIDERS ----------------------------------------------------

    private fun callGroq(userText: String, callback: (String?, Throwable?) -> Unit) {
        callOpenAiCompatible(
            url = GROQ_URL,
            apiKey = GROQ_API_KEY,
            model = GROQ_MODEL,
            userText = userText,
            callback = callback
        )
    }

    private fun callOpenRouter(userText: String, callback: (String?, Throwable?) -> Unit) {
        callOpenAiCompatible(
            url = OPENROUTER_URL,
            apiKey = OPENROUTER_API_KEY,
            model = OPENROUTER_MODEL,
            userText = userText,
            callback = callback,
            extraHeaders = mapOf(
                // OpenRouter asks for these two for free-tier usage; harmless if ignored.
                "HTTP-Referer" to "https://milo-app.local",
                "X-Title" to "Milo"
            )
        )
    }

    /**
     * Both Groq and OpenRouter speak the same OpenAI-style chat completions
     * API, so one function can drive either.
     */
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
                        // This is where your old "brain 503" / "used up free
                        // chat" messages were leaking straight to the user.
                        // Now we just treat it as a failure and let the
                        // caller fall back instead of displaying res.code.
                        callback(
                            null,
                            IOException("Provider returned HTTP ${res.code}")
                        )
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
}
