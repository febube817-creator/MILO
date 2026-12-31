package com.milo.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract

/**
 * Turns what you said into an action, the way Dexter does:
 * "open <thing>" -> opens a website or app
 * "text <name> <message>" -> opens an SMS draft to that contact
 * anything else -> goes to the AI brain (AiClient) for a spoken reply
 *
 * This is deliberately simple keyword matching so you can read and extend
 * it easily — swap in smarter intent parsing (or let the AI itself decide
 * the action) once this skeleton is running end to end.
 */
object CommandRouter {

    // Called from OverlayService once speech-to-text has produced `heard`.
    // `respond` is how we get a reply bubble/TTS back to the user.
    // `openFloating` is how we hand a URL to OverlayService's floating
    // browser window instead of launching a full-screen Intent for it.
    fun handle(
        context: Context,
        heard: String,
        openFloating: (String) -> Unit,
        respond: (String) -> Unit
    ) {
        val text = heard.trim().lowercase()

        when {
            text.startsWith("open ") -> {
                val target = text.removePrefix("open ").trim()
                openSomething(context, target, openFloating)
                respond("Opening $target in a floating window")
            }

            text.startsWith("text ") || text.startsWith("send a text to ") -> {
                handleTextCommand(context, text, respond)
            }

            text.startsWith("email ") -> {
                handleEmailCommand(context, text, respond)
            }

            text.contains("turn on the light") || text.contains("turn off the light") -> {
                // Hook point for smart-light control (e.g. Govee/Hue API).
                // See SmartHome.kt for where to add your light's API calls.
                val turningOn = text.contains("turn on")
                SmartHome.setLights(context, turningOn)
                respond(if (turningOn) "Lights on" else "Lights off")
            }

            else -> {
                // Default: let the AI brain answer naturally.
                AiClient.ask(context, heard) { reply, _ ->
                    respond(reply)
                }
            }
        }
    }

    // Known sites get their obvious mobile-web domain so "open tiktok"
    // floats tiktok.com instead of falling through to a Google search.
    private val knownSites = mapOf(
        "tiktok" to "tiktok.com",
        "youtube" to "youtube.com",
        "twitter" to "x.com",
        "x" to "x.com",
        "instagram" to "instagram.com",
        "whatsapp web" to "web.whatsapp.com",
        "reddit" to "reddit.com",
        "gmail" to "mail.google.com"
    )

    private fun openSomething(context: Context, target: String, openFloating: (String) -> Unit) {
        val looksLikeUrl = target.contains(".") && !target.contains(" ")

        // Android can't put a *different* installed app (like the real
        // TikTok app) into a floating window — that's an OS/OEM-level
        // feature, not something a regular app is allowed to force (see
        // README). So "open X" always opens X's website in Dexter's own
        // floating browser window, which we do control.
        val urlToFloat = when {
            looksLikeUrl -> target
            knownSites.containsKey(target) -> knownSites.getValue(target)
            else -> null
        }

        if (urlToFloat != null) {
            openFloating(urlToFloat)
            return
        }

        // Fallback for anything we don't recognize as a site/app: a floating
        // Google search for it, rather than failing silently.
        openFloating("https://www.google.com/search?q=$target")
    }

    private fun handleTextCommand(context: Context, text: String, respond: (String) -> Unit) {
        // Very naive parse: "text mum hey are you free tonight"
        val withoutPrefix = text
            .removePrefix("send a text to ")
            .removePrefix("text ")
            .trim()
        val parts = withoutPrefix.split(" ", limit = 2)
        if (parts.size < 2) {
            respond("Who do you want to text, and what should it say?")
            return
        }
        val contactName = parts[0]
        val message = parts[1]
        val number = lookupContactNumber(context, contactName)

        if (number == null) {
            respond("I couldn't find $contactName in your contacts.")
            return
        }

        val smsIntent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("smsto:$number")
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(smsIntent)
        respond("Drafted that text to $contactName")
    }

    private fun handleEmailCommand(context: Context, text: String, respond: (String) -> Unit) {
        // Naive parse: "email boss weekend plans are you free this weekend"
        // word 1 = who (matched against contact display name's email),
        // word 2 = treated as the subject, the rest as the body — exactly
        // like the floating compose box in the Dexter clips.
        val withoutPrefix = text.removePrefix("email ").trim()
        val parts = withoutPrefix.split(" ", limit = 3)
        if (parts.size < 2) {
            respond("Who's the email to, and what should it say?")
            return
        }
        val who = parts[0]
        val subject = parts.getOrNull(1) ?: "Hey"
        val body = parts.getOrNull(2) ?: ""
        val address = lookupContactEmail(context, who)

        val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_EMAIL, arrayOf(address ?: ""))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(emailIntent)
        respond(if (address != null) "Drafted that email to $who" else "Drafted the email — just add $who's address")
    }

    private fun lookupContactEmail(context: Context, name: String): String? {
        val resolver = context.contentResolver
        val cursor = resolver.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
            "${ContactsContract.CommonDataKinds.Email.DISPLAY_NAME} LIKE ?",
            arrayOf("%$name%"),
            null
        )
        cursor?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(ContactsContract.CommonDataKinds.Email.ADDRESS)
                return it.getString(idx)
            }
        }
        return null
    }

    private fun lookupContactNumber(context: Context, name: String): String? {
        val resolver = context.contentResolver
        val cursor = resolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            ),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$name%"),
            null
        )
        cursor?.use {
            if (it.moveToFirst()) {
                val numberIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                return it.getString(numberIdx)
            }
        }
        return null
    }
}
