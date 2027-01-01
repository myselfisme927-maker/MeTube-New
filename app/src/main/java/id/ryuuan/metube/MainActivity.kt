package id.ryuuan.metube

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.Rational
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var webContainer: FrameLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var topBar: LinearLayout
    private lateinit var btnQualityMode: TextView
    private lateinit var btnPip: TextView
    private lateinit var webView: BackgroundWebView

    private var adBlockEnabled = true
    private var autoMaxQuality = true
    private var desktopMode = false
    private var backgroundAudioEnabled = true
    private var autoPipOnHome = false
    private var blockedCount = 0

    private var wakeLock: PowerManager.WakeLock? = null

    // State fullscreen video
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var fullscreenContainer: FrameLayout? = null
    private var originalOrientation: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    private val mobileUrl = "https://m.youtube.com"
    private val desktopUrl = "https://www.youtube.com"
    private val desktopUA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private lateinit var defaultMobileUA: String

    // Subclass WebView agar audio tidak otomatis terhenti saat keluar aplikasi / layar mati
    inner class BackgroundWebView(context: Context) : WebView(context) {
        override fun onWindowVisibilityChanged(visibility: Int) {
            if (backgroundAudioEnabled && visibility != View.VISIBLE) {
                super.onWindowVisibilityChanged(View.VISIBLE)
            } else {
                super.onWindowVisibilityChanged(visibility)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        window.statusBarColor = Color.parseColor("#0F0F16")
        window.navigationBarColor = Color.parseColor("#0A0A0F")

        CookieManager.getInstance().setAcceptCookie(true)

        webContainer = findViewById(R.id.webContainer)
        progressBar = findViewById(R.id.progressBar)
        topBar = findViewById(R.id.topBar)
        btnQualityMode = findViewById(R.id.btnQualityMode)
        btnPip = findViewById(R.id.btnPip)

        webView = createWebView()
        webContainer.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            if (customView != null) {
                exitVideoFullscreen()
            } else if (webView.canGoBack()) {
                webView.goBack()
            }
        }

        findViewById<ImageButton>(R.id.btnReload).setOnClickListener {
            webView.reload()
        }

        btnPip.setOnClickListener {
            enterPipMode()
        }

        btnQualityMode.setOnClickListener {
            showQualityDialog()
        }

        findViewById<ImageButton>(R.id.btnMenu).setOnClickListener {
            showMainMenu()
        }

        val startUrl = intent?.dataString ?: mobileUrl
        webView.loadUrl(startUrl)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val url = intent.dataString
        if (!url.isNullOrBlank()) {
            webView.loadUrl(url)
        }
    }

    override fun onResume() {
        super.onResume()
        releaseWakeLock()
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        if (backgroundAudioEnabled) {
            acquireWakeLock()
        } else {
            webView.onPause()
        }
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (autoPipOnHome && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val url = webView.url ?: ""
            if (url.contains("watch") || url.contains("shorts") || customView != null) {
                enterPipMode()
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            topBar.visibility = View.GONE
            progressBar.visibility = View.GONE
        } else {
            if (customView == null) {
                topBar.visibility = View.VISIBLE
            }
        }
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            } catch (_: Exception) {
                Toast.makeText(this, "Pop-up PiP tidak tersedia di perangkat ini", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, "Fitur Pop-up (PiP) butuh Android 8.0+", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MeTube::BackgroundAudio")
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(2 * 60 * 60 * 1000L) // Maks 2 jam untuk hemat baterai
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
    }

    private fun injectBackgroundAudioGuard(view: WebView?) {
        if (!backgroundAudioEnabled || view == null) return
        val js = """
            (function() {
                if (window.__metubeBgGuard) return;
                window.__metubeBgGuard = true;
                try {
                    Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
                    Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
                    document.addEventListener('visibilitychange', e => e.stopImmediatePropagation(), true);
                } catch (e) {}
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): BackgroundWebView {
        val wv = BackgroundWebView(this)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)

        wv.setBackgroundColor(Color.parseColor("#0A0A0F"))
        defaultMobileUA = wv.settings.userAgentString.replace("; wv", "").replace("Version/4.0 ", "")

        wv.settings.apply {
            javaScriptEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(false)
            userAgentString = defaultMobileUA
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                progressBar.progress = newProgress
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                originalOrientation = requestedOrientation
                customView = view
                customViewCallback = callback
                topBar.visibility = View.GONE

                val decor = window.decorView as FrameLayout
                fullscreenContainer = FrameLayout(this@MainActivity).apply {
                    setBackgroundColor(Color.BLACK)
                    addView(
                        view,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                }
                decor.addView(
                    fullscreenContainer,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    )
            }

            override fun onHideCustomView() {
                exitVideoFullscreen()
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: return false
                val host = uri.host?.lowercase() ?: ""
                if (scheme == "http" || scheme == "https") {
                    if (host.contains("youtube.com") || host.contains("youtu.be") ||
                        host.contains("google.com") || host.contains("gstatic.com")
                    ) {
                        return false
                    }
                }
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    true
                } catch (_: Exception) {
                    true
                }
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                if (adBlockEnabled && YouTubeAdBlock.isBlocked(request?.url)) {
                    blockedCount++
                    return YouTubeAdBlock.emptyResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (adBlockEnabled) {
                    YouTubeAdBlock.injectAdBlockerAndQuality(view, autoMaxQuality)
                }
                injectBackgroundAudioGuard(view)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                CookieManager.getInstance().flush()
                if (adBlockEnabled) {
                    YouTubeAdBlock.injectAdBlockerAndQuality(view, autoMaxQuality)
                }
                injectBackgroundAudioGuard(view)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    val html = """
                        <html><body style="font-family:sans-serif;background:#0a0a0f;color:#ffffff;padding:32px;text-align:center;">
                        <h2 style="color:#ff1e42;">MeTube By Ryuuan</h2>
                        <p style="color:#94a3b8;">Koneksi terputus atau halaman tidak dapat dimuat.</p>
                        <button onclick="location.reload()" style="padding:12px 22px;border:none;border-radius:10px;background:#ff1e42;color:#fff;font-weight:bold;">Muat Ulang</button>
                        </body></html>
                    """.trimIndent()
                    view?.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                }
            }
        }

        return wv
    }

    private fun switchDesktopMode(enableDesktop: Boolean) {
        desktopMode = enableDesktop
        val currentUrl = webView.url ?: mobileUrl
        webView.settings.userAgentString = if (desktopMode) desktopUA else defaultMobileUA
        btnQualityMode.text = if (desktopMode) "MAX" else "HD"

        val targetUrl = if (desktopMode) {
            currentUrl.replace("m.youtube.com", "www.youtube.com")
        } else {
            currentUrl.replace("www.youtube.com", "m.youtube.com")
        }
        webView.loadUrl(if (targetUrl.startsWith("http")) targetUrl else if (desktopMode) desktopUrl else mobileUrl)
        val label = if (desktopMode) "Mode Desktop MAX aktif (buka menu Gear untuk 1080p/2K/4K)" else "Mode Mobile HD aktif"
        Toast.makeText(this, label, Toast.LENGTH_LONG).show()
    }

    private fun showQualityDialog() {
        val options = arrayOf(
            "Mode Mobile Ringan (HD) ${if (!desktopMode) "✓" else ""}",
            "Mode Desktop Tanpa Batas Resolusi (1080p/2K/4K) ${if (desktopMode) "✓" else ""}",
            "Auto Kualitas Tertinggi: ${if (autoMaxQuality) "AKTIF" else "Mati"}"
        )
        AlertDialog.Builder(this)
            .setTitle("Pengaturan Resolusi — MeTube")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> switchDesktopMode(false)
                    1 -> switchDesktopMode(true)
                    2 -> {
                        autoMaxQuality = !autoMaxQuality
                        webView.reload()
                        Toast.makeText(
                            this,
                            "Auto kualitas tertinggi: ${if (autoMaxQuality) "AKTIF" else "Mati"}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun showMainMenu() {
        val items = arrayOf(
            "Beranda MeTube",
            "Jendela Pop-up (PiP) Sekarang",
            "Audio Latar Belakang: ${if (backgroundAudioEnabled) "AKTIF" else "Mati"}",
            "Auto Pop-up saat tekan Home: ${if (autoPipOnHome) "AKTIF" else "Mati"}",
            "Ad-Blocker: ${if (adBlockEnabled) "AKTIF" else "Mati"} (Iklan diblokir: $blockedCount)",
            "Mode Resolusi (${if (desktopMode) "Desktop MAX" else "Mobile HD"})",
            "Bersihkan Cache",
            "Bagikan Video",
            "Tentang MeTube By Ryuuan"
        )
        AlertDialog.Builder(this)
            .setTitle("MeTube By Ryuuan")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> webView.loadUrl(if (desktopMode) desktopUrl else mobileUrl)
                    1 -> enterPipMode()
                    2 -> {
                        backgroundAudioEnabled = !backgroundAudioEnabled
                        if (!backgroundAudioEnabled) releaseWakeLock()
                        Toast.makeText(
                            this,
                            "Audio latar belakang: ${if (backgroundAudioEnabled) "AKTIF" else "Mati"}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    3 -> {
                        autoPipOnHome = !autoPipOnHome
                        Toast.makeText(
                            this,
                            "Auto Pop-up saat Home: ${if (autoPipOnHome) "AKTIF" else "Mati"}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    4 -> {
                        adBlockEnabled = !adBlockEnabled
                        webView.reload()
                        Toast.makeText(
                            this,
                            "Ad-Blocker ${if (adBlockEnabled) "AKTIF" else "DIMATIKAN"}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    5 -> showQualityDialog()
                    6 -> {
                        webView.clearCache(true)
                        Toast.makeText(this, "Cache dibersihkan", Toast.LENGTH_SHORT).show()
                    }
                    7 -> {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, webView.url ?: mobileUrl)
                        }
                        startActivity(Intent.createChooser(share, "Bagikan Tautan"))
                    }
                    8 -> showAboutDialog()
                }
            }
            .show()
    }

    private fun showAboutDialog() {
        val msg = """
            Versi: 1.1.0
            Hak Cipta: © 2027 Ryuuan

            Pemutar video ringan dengan pemblokir iklan berlapis, auto-skip, layar penuh landscape otomatis, jendela Pop-up (PiP), pemutar audio latar belakang, dan mode Desktop untuk memilih resolusi setinggi mungkin yang didukung video & perangkat.

            Iklan terblokir sesi ini: $blockedCount
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("MeTube By Ryuuan")
            .setMessage(msg)
            .setPositiveButton("Oke", null)
            .show()
    }

    private fun exitVideoFullscreen() {
        val container = fullscreenContainer ?: return
        val decor = window.decorView as FrameLayout
        decor.removeView(container)
        fullscreenContainer = null
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        topBar.visibility = View.VISIBLE
        requestedOrientation = originalOrientation
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customView != null) {
            exitVideoFullscreen()
            return
        }
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_MODERATE) {
            webView.clearCache(false)
        }
    }
}
