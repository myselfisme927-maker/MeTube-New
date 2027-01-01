package id.ryuuan.metube

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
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
    private lateinit var webView: WebView

    private var adBlockEnabled = true
    private var autoMaxQuality = true
    private var desktopMode = false
    private var blockedCount = 0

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

        btnQualityMode.setOnClickListener {
            showQualityDialog()
        }

        findViewById<ImageButton>(R.id.btnMenu).setOnClickListener {
            showMainMenu()
        }

        val startUrl = intent?.dataString ?: mobileUrl
        webView.loadUrl(startUrl)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val url = intent?.dataString
        if (!url.isNullOrBlank()) {
            webView.loadUrl(url)
        }
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val wv = WebView(this)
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
                    // Tetap di dalam MeTube untuk YouTube & Google login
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
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                CookieManager.getInstance().flush()
                if (adBlockEnabled) {
                    YouTubeAdBlock.injectAdBlockerAndQuality(view, autoMaxQuality)
                }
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
                    1 -> {
                        adBlockEnabled = !adBlockEnabled
                        webView.reload()
                        Toast.makeText(
                            this,
                            "Ad-Blocker ${if (adBlockEnabled) "AKTIF" else "DIMATIKAN"}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    2 -> showQualityDialog()
                    3 -> {
                        webView.clearCache(true)
                        Toast.makeText(this, "Cache dibersihkan", Toast.LENGTH_SHORT).show()
                    }
                    4 -> {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, webView.url ?: mobileUrl)
                        }
                        startActivity(Intent.createChooser(share, "Bagikan Tautan"))
                    }
                    5 -> showAboutDialog()
                }
            }
            .show()
    }

    private fun showAboutDialog() {
        AlertDialog.Builder(this)
            .setTitle("MeTube By Ryuuan")
            .setMessage(
                "Versi: 1.0.0
" +
                    "Hak Cipta: © 2027 Ryuuan

" +
                    "Pemutar video ringan dengan pemblokir iklan berlapis, auto-skip, layar penuh landscape otomatis, dan mode Desktop untuk memilih resolusi setinggi mungkin yang didukung video & perangkat.

" +
                    "Iklan terblokir sesi ini: $blockedCount"
            )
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
