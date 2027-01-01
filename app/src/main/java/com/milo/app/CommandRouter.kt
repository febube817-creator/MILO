package com.milo.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telephony.SmsManager
import androidx.core.content.ContextCompat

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

    // A text command is never sent immediately — we stage it here and wait
    // for a plain "yes" on the *next* utterance before anything goes out.
    // This is what makes "asked to send messages but it just swishes off"
    // go away: previously there was no send step at all, just a draft
    // handed off to the real Messages app.
    private data class PendingSms(val number: String, val contactName: String, val message: String)
    private var pendingSms: PendingSms? = null

    private val affirmatives = setOf(
        "yes", "yeah", "yep", "yup", "send it", "send", "do it", "confirm", "go ahead"
    )
    private val negatives = setOf(
        "no", "nope", "cancel", "don't", "dont", "never mind", "nevermind", "stop"
    )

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

        // A pending "send this text?" confirmation always takes priority
        // over normal routing, but only for one turn — if the next thing
        // said isn't a yes/no, drop it instead of firing on a stray later
        // "yes" that meant something else.
        pendingSms?.let { pending ->
            when (text) {
                in affirmatives -> {
                    pendingSms = null
                    sendSmsNow(context, pending, respond)
                    return
                }
                in negatives -> {
                    pendingSms = null
                    respond("Okay, I won't send that.")
                    return
                }
                else -> pendingSms = null
            }
        }

        when {
            text.startsWith("open ") -> {
                val target = text.removePrefix("open ").trim()
                respond(openSomething(context, target, openFloating))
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
    // floats tiktok.com instead of falling through to a Google search, but
    // only as a fallback — see knownApps below, which is tried first.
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

    // If the real app is installed, "open X" should open *that*, full
    // screen, like tapping its icon would — not a floating web replica.
    // The floating browser (FloatingBrowserWindow) is still useful as a
    // fallback for sites with no app, but forcing everything through it,
    // TikTok included, was the "I hate that opening tiktok on float mode"
    // complaint: it's slower, logs you out, and isn't the real app.
    private val knownApps = mapOf(
        "tiktok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        "youtube" to listOf("com.google.android.youtube"),
        "twitter" to listOf("com.twitter.android"),
        "x" to listOf("com.twitter.android"),
        "instagram" to listOf("com.instagram.android"),
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "reddit" to listOf("com.reddit.frontpage"),
        "gmail" to listOf("com.google.android.gm")
    )

    private fun openSomething(context: Context, target: String, openFloating: (String) -> Unit): String {
        val looksLikeUrl = target.contains(".") && !target.contains(" ")

        knownApps[target]?.forEach { pkg ->
            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                return "Opening $target"
            }
        }

        // Not installed (or not a known app) — fall back to the floating
        // web browser we do fully control.
        val urlToFloat = when {
            looksLikeUrl -> target
            knownSites.containsKey(target) -> knownSites.getValue(target)
            else -> null
        }

        if (urlToFloat != null) {
            openFloating(urlToFloat)
            return "Opening $target in a floating window"
        }

        // Fallback for anything we don't recognize as a site/app: a floating
        // Google search for it, rather than failing silently.
        openFloating("https://www.google.com/search?q=$target")
        return "Opening $target in a floating window"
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

        // Stage it and wait for a plain "yes" — see the pendingSms check
        // at the top of handle(). Nothing is sent and no other app opens
        // until that confirmation comes in.
        pendingSms = PendingSms(number, contactName, message)
        respond("Send \"$message\" to $contactName? Just say yes.")
    }

    private fun sendSmsNow(context: Context, pending: PendingSms, respond: (String) -> Unit) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context, Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            respond("I need SMS permission to send that myself — check Milo's app permissions.")
            return
        }

        try {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                context.getSystemService(SmsManager::class.java)
            else
                @Suppress("DEPRECATION") SmsManager.getDefault()

            // Split manually since sendMultipartTextMessage needs the pieces
            // the carrier will actually send as; divideMessage handles SMS
            // concatenation for anything longer than one segment.
            val parts = smsManager.divideMessage(pending.message)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(pending.number, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(pending.number, null, pending.message, null, null)
            }
            respond("Sent to ${pending.contactName}.")
        } catch (e: Exception) {
            respond("Something went wrong sending that: ${e.message}")
        }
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
