package id.ryuuan.metube

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat

class FloatingPlayerService : Service() {

    companion object {
        const val CHANNEL_ID = "metube_floating_channel"
        const val NOTIF_ID = 2002

        const val EXTRA_URL = "extra_url"
        const val EXTRA_START_SEC = "extra_start_sec"
        const val EXTRA_TITLE = "extra_title"

        const val ACTION_CLOSE = "id.ryuuan.metube.FLOATING_CLOSE"

        fun start(context: Context, url: String, startSeconds: Int = 0, title: String? = null) {
            val intent = Intent(context, FloatingPlayerService::class.java).apply {
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_START_SEC, startSeconds)
                putExtra(EXTRA_TITLE, title ?: "Pop-up MeTube")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, FloatingPlayerService::class.java))
            } catch (_: Exception) {}
        }
    }

    private lateinit var windowManager: WindowManager
    private var rootView: LinearLayout? = null
    private var webView: WebView? = null
    private var webHolder: FrameLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var titleText: TextView? = null
    private var btnPlayPause: TextView? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentUrl: String = "https://m.youtube.com"
    private var currentTitle: String = "Pop-up MeTube"
    private var isPlaying = true
    private var sizeIndex = 1 // 0 = kecil, 1 = sedang, 2 = besar
    private val sizeWidthsDp = intArrayOf(200, 280, 350)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE) {
            stopSelf()
            return START_NOT_STICKY
        }

        val rawUrl = intent?.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() }
        val startSec = intent?.getIntExtra(EXTRA_START_SEC, 0) ?: 0
        val title = intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }

        if (title != null) {
            currentTitle = title.replace(" - YouTube", "").replace(" - MeTube", "").trim()
        }
        if (rawUrl != null) {
            currentUrl = buildFloatingUrl(rawUrl, startSec)
        }

        startForegroundCompat()
        acquireLocks()

        if (rootView == null) {
            createFloatingWindow()
        } else {
            titleText?.text = currentTitle
            isPlaying = true
            btnPlayPause?.text = "❚❚"
        }

        webView?.loadUrl(currentUrl)
        return START_NOT_STICKY
    }

    private fun buildFloatingUrl(rawUrl: String, startSec: Int): String {
        val base = rawUrl
            .replace("www.youtube.com", "m.youtube.com")
            .trim()
        if (startSec <= 2 || !base.contains("/watch")) return base
        return try {
            val uri = Uri.parse(base)
            val builder = uri.buildUpon().clearQuery()
            for (name in uri.queryParameterNames) {
                if (name != "t" && name != "start") {
                    uri.getQueryParameter(name)?.let { builder.appendQueryParameter(name, it) }
                }
            }
            builder.appendQueryParameter("t", "${startSec}s")
            builder.build().toString()
        } catch (_: Exception) {
            base
        }
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Exception) {
            try {
                startForeground(NOTIF_ID, notification)
            } catch (_: Exception) {}
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "MeTube Pop-up Player",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menjaga pemutar pop-up mengambang tetap aktif"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPi = PendingIntent.getActivity(this, 301, openIntent, flags)

        val closeIntent = Intent(this, FloatingPlayerService::class.java).apply {
            action = ACTION_CLOSE
        }
        val closePi = PendingIntent.getService(this, 302, closeIntent, flags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Pop-up MeTube Aktif")
            .setContentText(currentTitle)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Tutup", closePi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    @SuppressLint("ClickableViewAccessibility", "SetJavaScriptEnabled")
    private fun createFloatingWindow() {
        val dm = resources.displayMetrics
        val maxAllowedWidth = (dm.widthPixels * 0.92f).toInt()
        val widthPx = dp(sizeWidthsDp[sizeIndex]).coerceAtMost(maxAllowedWidth)
        val videoHeightPx = (widthPx * 9) / 16

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (dm.widthPixels - widthPx) / 2
            y = dp(90)
        }
        params = lp

        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#0F0F16"))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.parseColor("#334155"))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            clipToOutline = true
            elevation = dp(12).toFloat()
        }

        // --- HEADER BAR (Drag handle + Resize + Expand + Close) ---
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#181824"))
            setPadding(dp(10), dp(6), dp(6), dp(6))
        }

        val tvTitle = TextView(this).apply {
            text = currentTitle
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 11f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleText = tvTitle
        header.addView(tvTitle)

        fun headerBtn(label: String, colorHex: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                setTextColor(Color.parseColor(colorHex))
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(7), dp(2), dp(7), dp(2))
                setOnClickListener { onClick() }
            }
        }

        header.addView(headerBtn("⤢", "#CBD5E1") { cycleSize() })
        header.addView(headerBtn("↗", "#38BDF8") { expandToMainApp() })
        header.addView(headerBtn("✕", "#FF6B84") { stopSelf() })

        // Drag header untuk menggeser pop-up bebas
        header.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0f
            private var touchY = 0f

            override fun onTouch(v: View?, event: MotionEvent): Boolean {
                val p = params ?: return false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = p.x
                        startY = p.y
                        touchX = event.rawX
                        touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - touchX).toInt()
                        val dy = (event.rawY - touchY).toInt()
                        val maxX = (dm.widthPixels - p.width).coerceAtLeast(0)
                        val maxY = (dm.heightPixels - dp(120)).coerceAtLeast(0)
                        p.x = (startX + dx).coerceIn(0, maxX)
                        p.y = (startY + dy).coerceIn(0, maxY)
                        try {
                            windowManager.updateViewLayout(rootView, p)
                        } catch (_: Exception) {}
                        return true
                    }
                }
                return false
            }
        })
        root.addView(header)

        // --- VIDEO WEBVIEW AREA (16:9) ---
        val holder = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, videoHeightPx)
        }
        webHolder = holder

        val wv = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                userAgentString = userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
            }
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    if (YouTubeAdBlock.isBlocked(request?.url)) {
                        return YouTubeAdBlock.emptyResponse()
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    YouTubeAdBlock.injectEarlyShield(view)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    YouTubeAdBlock.injectAdBlockerAndQuality(view, true)
                    injectFloatingPlayerCss(view)
                    mainHandler.postDelayed({ ensureAutoPlay() }, 600L)
                    mainHandler.postDelayed({ ensureAutoPlay() }, 1600L)
                    val pageTitle = view?.title?.replace(" - YouTube", "")?.trim()
                    if (!pageTitle.isNullOrBlank()) {
                        currentTitle = pageTitle
                        titleText?.text = currentTitle
                    }
                }
            }
        }
        webView = wv
        holder.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(holder)

        // --- BOTTOM CONTROL BAR (-10d / Play-Pause / +10d / Drag Resize ◢) ---
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#14141E"))
            setPadding(dp(6), dp(4), dp(4), dp(4))
        }

        fun ctrlBtn(label: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(4), dp(10), dp(4))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { onClick() }
            }
        }

        controls.addView(ctrlBtn("-10d") { seekBy(-10) })
        val playBtn = ctrlBtn("❚❚") { togglePlayPause() }
        btnPlayPause = playBtn
        controls.addView(playBtn)
        controls.addView(ctrlBtn("+10d") { seekBy(10) })

        // Pegangan resize bebas di pojok kanan bawah (seret untuk besar/kecil)
        val resizeHandle = TextView(this).apply {
            text = "◢"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(2), dp(8), dp(2))
            setOnTouchListener(object : View.OnTouchListener {
                private var startRawX = 0f
                private var startRawY = 0f
                private var startWidth = 0

                override fun onTouch(v: View?, event: MotionEvent): Boolean {
                    val p = params ?: return false
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            startRawX = event.rawX
                            startRawY = event.rawY
                            startWidth = p.width
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (event.rawX - startRawX).toInt()
                            val dy = (event.rawY - startRawY).toInt()
                            // Pakai perubahan terbesar antara geser kanan/bawah agar responsif
                            val delta = if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) dx else (dy * 16) / 9
                            val minW = dp(160)
                            val maxW = (dm.widthPixels * 0.96f).toInt()
                            applyWindowWidth((startWidth + delta).coerceIn(minW, maxW))
                            return true
                        }
                    }
                    return false
                }
            })
        }
        controls.addView(resizeHandle)

        root.addView(controls)

        rootView = root
        try {
            windowManager.addView(root, lp)
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun applyWindowWidth(targetWidthPx: Int) {
        val dm = resources.displayMetrics
        val minW = dp(160)
        val maxW = (dm.widthPixels * 0.96f).toInt()
        val newW = targetWidthPx.coerceIn(minW, maxW)
        val newH = (newW * 9) / 16

        val p = params ?: return
        val rv = rootView ?: return
        val wh = webHolder ?: return

        p.width = newW
        val maxX = (dm.widthPixels - newW).coerceAtLeast(0)
        val maxY = (dm.heightPixels - dp(120)).coerceAtLeast(0)
        p.x = p.x.coerceIn(0, maxX)
        p.y = p.y.coerceIn(0, maxY)

        val whLp = wh.layoutParams
        whLp.width = ViewGroup.LayoutParams.MATCH_PARENT
        whLp.height = newH
        wh.layoutParams = whLp
        wh.requestLayout()
        rv.requestLayout()
        try {
            windowManager.updateViewLayout(rv, p)
        } catch (_: Exception) {}
    }

    private fun cycleSize() {
        sizeIndex = (sizeIndex + 1) % sizeWidthsDp.size
        applyWindowWidth(dp(sizeWidthsDp[sizeIndex]))
    }

    private fun togglePlayPause() {
        isPlaying = !isPlaying
        btnPlayPause?.text = if (isPlaying) "❚❚" else "▶"
        val js = if (isPlaying) {
            "(function(){const v=document.querySelector('video');if(v&&v.paused)v.play().catch(function(){});})();"
        } else {
            "(function(){const v=document.querySelector('video');if(v&&!v.paused)v.pause();})();"
        }
        webView?.evaluateJavascript(js, null)
    }

    private fun seekBy(seconds: Int) {
        val js = "(function(){const v=document.querySelector('video');if(!v)return;v.currentTime=Math.max(0,(v.currentTime||0)+($seconds));})();"
        webView?.evaluateJavascript(js, null)
    }

    private fun ensureAutoPlay() {
        if (!isPlaying) return
        webView?.evaluateJavascript(
            "(function(){const v=document.querySelector('video');if(v&&v.paused&&!v.ended){v.muted=false;v.play().catch(function(){});}})();",
            null
        )
    }

    private fun expandToMainApp() {
        val probeJs = "(function(){const v=document.querySelector('video');return v?Math.floor(v.currentTime||0):0;})();"
        val wv = webView
        if (wv == null) {
            launchMainAndStop(0)
            return
        }
        wv.evaluateJavascript(probeJs) { raw ->
            val sec = raw?.replace("\"", "")?.trim()?.toIntOrNull() ?: 0
            launchMainAndStop(sec)
        }
    }

    private fun launchMainAndStop(sec: Int) {
        val target = buildFloatingUrl(webView?.url ?: currentUrl, sec)
        val intent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse(target)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {}
        stopSelf()
    }

    private fun injectFloatingPlayerCss(view: WebView?) {
        if (view == null) return
        val js = """
            (function() {
                if (window.__metubeFloatGuard) return;
                window.__metubeFloatGuard = true;
                try {
                    Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true });
                    Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
                    document.addEventListener('visibilitychange', function(e) { e.stopImmediatePropagation(); }, true);
                } catch (e) {}
                let st = document.getElementById('metube-float-css');
                if (!st) {
                    st = document.createElement('style');
                    st.id = 'metube-float-css';
                    st.textContent = `
                        html, body {
                            margin: 0 !important;
                            padding: 0 !important;
                            overflow: hidden !important;
                            background: #000 !important;
                        }
                        #player-container-id,
                        #movie_player,
                        .html5-video-player,
                        ytm-watch-flexy .player-container,
                        .player-api {
                            position: fixed !important;
                            inset: 0 !important;
                            width: 100vw !important;
                            height: 100vh !important;
                            z-index: 2147483640 !important;
                            background: #000 !important;
                            margin: 0 !important;
                            padding: 0 !important;
                        }
                        video {
                            position: fixed !important;
                            inset: 0 !important;
                            width: 100vw !important;
                            height: 100vh !important;
                            object-fit: contain !important;
                            background: #000 !important;
                            z-index: 2147483645 !important;
                        }
                        ytm-mobile-topbar-renderer,
                        ytm-pivot-bar-renderer,
                        #masthead-container,
                        ytm-item-section-renderer,
                        .ytp-chrome-top,
                        .ytp-chrome-bottom,
                        .player-controls-content,
                        .ytp-pause-overlay {
                            display: none !important;
                            opacity: 0 !important;
                            pointer-events: none !important;
                        }
                    `;
                    (document.head || document.documentElement).appendChild(st);
                }
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireLocks() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MeTube::FloatingPlayer")
            }
            if (wakeLock?.isHeld == false) wakeLock?.acquire(2 * 60 * 60 * 1000L)
        } catch (_: Exception) {}
        try {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "MeTube::FloatingWifi")
            }
            if (wifiLock?.isHeld == false) wifiLock?.acquire()
        } catch (_: Exception) {}
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        releaseLocks()
        try {
            webView?.stopLoading()
            webView?.destroy()
        } catch (_: Exception) {}
        webView = null
        try {
            rootView?.let { windowManager.removeView(it) }
        } catch (_: Exception) {}
        rootView = null
        super.onDestroy()
    }
}
