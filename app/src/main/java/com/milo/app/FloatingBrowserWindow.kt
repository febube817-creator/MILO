package com.milo.app

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView

/**
 * A real floating window Dexter *can* control: a small draggable, resizable
 * browser overlay that lives inside our own app's overlay permission.
 *
 * This is deliberately NOT trying to force the real TikTok app into a
 * floating window — Android won't let a third-party app do that (see the
 * notes in CommandRouter.kt / the README). This instead opens the mobile
 * web version of whatever site you asked for, in a window you can drag,
 * resize, and close, which is the part of "open X like a floating popup"
 * we can actually deliver reliably.
 */
class FloatingBrowserWindow(private val appContext: Context) {

    private val windowManager =
        appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootView: View? = null
    private var webView: WebView? = null
    private lateinit var params: WindowManager.LayoutParams

    fun show(url: String) {
        if (rootView != null) {
            // Already open — just navigate it to the new site.
            loadUrl(url)
            return
        }

        // WebView wants a themed context, not a bare Service context.
        val themedContext = ContextThemeWrapper(appContext, R.style.Theme_Milo)
        val inflater = LayoutInflater.from(themedContext)
        val view = inflater.inflate(R.layout.overlay_browser, null)
        rootView = view

        val titleBar = view.findViewById<View>(R.id.browserTitleBar)
        val closeBtn = view.findViewById<TextView>(R.id.browserCloseBtn)
        val titleText = view.findViewById<TextView>(R.id.browserTitle)
        val contentFrame = view.findViewById<FrameLayout>(R.id.browserContentFrame)
        val resizeHandle = view.findViewById<TextView>(R.id.browserResizeHandle)

        webView = view.findViewById<WebView>(R.id.browserWebView).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // A standard mobile Chrome UA avoids some "open our app instead"
            // interstitials that WebView's default UA string triggers.
            settings.userAgentString =
                "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36"
            webViewClient = object : WebViewClient() {}
            webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    titleText.text = title ?: url
                }
            }
        }

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 60
        params.y = 200

        windowManager.addView(view, params)

        closeBtn.setOnClickListener { close() }
        makeDraggable(titleBar)
        makeResizable(resizeHandle, contentFrame)
        loadUrl(url)
    }

    private fun loadUrl(url: String) {
        val fullUrl = if (url.startsWith("http")) url else "https://$url"
        webView?.loadUrl(fullUrl)
    }

    private fun makeDraggable(handle: View) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f

        handle.setOnTouchListener { _, event ->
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
                    rootView?.let { windowManager.updateViewLayout(it, params) }
                    true
                }
                else -> false
            }
        }
    }

    private fun makeResizable(handle: View, contentFrame: FrameLayout) {
        var startWidth = contentFrame.layoutParams.width
        var startHeight = contentFrame.layoutParams.height
        var touchX = 0f
        var touchY = 0f
        val density = appContext.resources.displayMetrics.density
        val minSizePx = (200 * density).toInt()

        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startWidth = contentFrame.layoutParams.width
                    startHeight = contentFrame.layoutParams.height
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val newWidth = (startWidth + (event.rawX - touchX)).toInt().coerceAtLeast(minSizePx)
                    val newHeight = (startHeight + (event.rawY - touchY)).toInt().coerceAtLeast(minSizePx)
                    contentFrame.layoutParams = contentFrame.layoutParams.apply {
                        width = newWidth
                        height = newHeight
                    }
                    rootView?.let { windowManager.updateViewLayout(it, params) }
                    true
                }
                else -> false
            }
        }
    }

    fun close() {
        rootView?.let {
            webView?.destroy()
            windowManager.removeView(it)
        }
        rootView = null
        webView = null
    }

    fun isOpen(): Boolean = rootView != null
}
