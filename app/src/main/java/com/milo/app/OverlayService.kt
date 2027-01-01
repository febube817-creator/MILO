package com.milo.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import java.util.Locale

/**
 * The heart of the Dexter clone: a foreground service that
 *  1) draws the floating cat over every other app (WindowManager overlay)
 *  2) keeps a speech recognizer running so you can just talk to it
 *  3) speaks replies back with TextToSpeech
 *  4) hands whatever you said to CommandRouter to decide what to do
 *
 * WAKE WORD NOTE:
 * True always-listening wake-word detection (so it's silent until you say
 * "Dexter") needs an offline wake-word engine like Picovoice Porcupine or
 * Vosk, because Android's built-in SpeechRecognizer can't listen forever
 * in the background cheaply. This skeleton approximates it by restarting
 * short recognition passes in a loop and only acting when the transcript
 * contains the wake word "dexter". Swap in Porcupine later for a snappier,
 * battery-friendlier wake word.
 */
class OverlayService : Service(), RecognitionListener, TextToSpeech.OnInitListener {

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: View
    private lateinit var catView: ImageView
    private lateinit var bubbleText: TextView
    private lateinit var params: WindowManager.LayoutParams

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var listening = false
    private val floatingBrowser by lazy { FloatingBrowserWindow(this) }
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundWithNotification()
        tts = TextToSpeech(this, this)
        addOverlayView()
        startListeningLoop()
    }

    // ---- Foreground notification (required to keep the service alive) ----

    private fun startForegroundWithNotification() {
        val channelId = "milo_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId, "Milo", NotificationManager.IMPORTANCE_MIN
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Milo is watching over your screen")
            .setSmallIcon(android.R.drawable.sym_def_app_icon)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
        startForeground(1, notification)
    }

    // ---- The floating cat overlay ----

    private fun addOverlayView() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        overlayView = LayoutInflater.from(this).inflate(R.layout.overlay_cat, null)
        catView = overlayView.findViewById(R.id.catView)
        bubbleText = overlayView.findViewById(R.id.bubbleText)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 0
        params.y = 300

        windowManager.addView(overlayView, params)
        makeDraggable()
    }

    /** Lets you drag the cat around the screen, like Dexter's widget. */
    private fun makeDraggable() {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f

        catView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - touchX).toInt()
                    params.y = initialY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(overlayView, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    // Tap (no real drag) also works as tap-to-talk, in case
                    // you'd rather trigger it manually than rely on the
                    // wake-word loop below.
                    val moved = Math.abs(event.rawX - touchX) > 15 || Math.abs(event.rawY - touchY) > 15
                    if (!moved) restartListening(force = true)
                    true
                }
                else -> false
            }
        }
    }

    private fun showBubble(text: String) {
        bubbleText.text = text
        bubbleText.visibility = View.VISIBLE
        bubbleText.postDelayed({ bubbleText.visibility = View.GONE }, 6000)
    }

    // ---- Speech in ----

    private fun startListeningLoop() {
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer?.setRecognitionListener(this)
        restartListening(force = false)
    }

    private fun restartListening(force: Boolean) {
        if (listening && !force) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        listening = true
        speechRecognizer?.startListening(intent)
    }

    override fun onResults(results: android.os.Bundle?) {
        listening = false
        val heard = results
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?: ""

        val lower = heard.lowercase()
        if (lower.contains("milo")) {
            val command = lower.substringAfter("milo").trim().ifEmpty { heard }
            showBubble("You: $heard")
            CommandRouter.handle(
                context = this,
                heard = command,
                openFloating = { url -> floatingBrowser.show(url) },
                respond = { reply ->
                    // AiClient's network callback (used for general
                    // questions) fires on a background thread, not the
                    // main thread — touching a View or TTS from there
                    // throws silently and used to make Milo look like it
                    // just sat there listening forever. Always hop back
                    // to the main thread before updating UI or speaking.
                    mainHandler.post {
                        showBubble(reply)
                        speak(reply)
                    }
                }
            )
        }
        // Whether or not it heard the wake word, keep the loop going so it's
        // always ready — this is the "always on" behaviour Dexter has.
        restartListening(force = true)
    }

    override fun onError(error: Int) {
        listening = false
        // Common on emulators / when mic briefly busy — just try again.
        restartListening(force = true)
    }

    // Unused RecognitionListener callbacks we don't need to act on:
    override fun onReadyForSpeech(params: android.os.Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onPartialResults(partialResults: android.os.Bundle?) {}
    override fun onEvent(eventType: Int, params: android.os.Bundle?) {}

    // ---- Speech out ----

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.getDefault()
        }
    }

    private fun speak(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "milo_reply")
    }

    override fun onDestroy() {
        super.onDestroy()
        speechRecognizer?.destroy()
        tts?.shutdown()
        if (floatingBrowser.isOpen()) floatingBrowser.close()
        if (::overlayView.isInitialized) {
            windowManager.removeView(overlayView)
        }
    }
}
