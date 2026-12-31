package com.milo.app

import android.content.Context

/**
 * Where Milo's AI keys actually live.
 *
 * They are NEVER hardcoded in source anymore (this repo is public on
 * GitHub — a hardcoded key would get scraped and abused within hours).
 * Instead each person pastes their own free keys into the in-app
 * Settings screen, and they're stored in a private SharedPreferences
 * file that only this app can read.
 *
 * Get free keys at:
 *   Groq:       https://console.groq.com/keys
 *   OpenRouter: https://openrouter.ai/keys
 *   Gemini:     https://aistudio.google.com/apikey
 */
object ApiKeys {

    private const val PREFS_NAME = "milo_keys"
    private const val KEY_GROQ = "groq_key"
    private const val KEY_OPENROUTER = "openrouter_key"
    private const val KEY_GEMINI = "gemini_key"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getGroqKey(context: Context): String = prefs(context).getString(KEY_GROQ, "") ?: ""
    fun getOpenRouterKey(context: Context): String = prefs(context).getString(KEY_OPENROUTER, "") ?: ""
    fun getGeminiKey(context: Context): String = prefs(context).getString(KEY_GEMINI, "") ?: ""

    fun hasAnyKey(context: Context): Boolean =
        getGroqKey(context).isNotBlank() || getOpenRouterKey(context).isNotBlank() || getGeminiKey(context).isNotBlank()

    fun save(context: Context, groq: String, openRouter: String, gemini: String) {
        prefs(context).edit()
            .putString(KEY_GROQ, groq.trim())
            .putString(KEY_OPENROUTER, openRouter.trim())
            .putString(KEY_GEMINI, gemini.trim())
            .apply()
    }
}
