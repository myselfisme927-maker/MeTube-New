package id.ryuuan.metube

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.graphics.drawable.Icon
import androidx.lifecycle.Lifecycle
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Rational
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import kotlin.math.abs
import android.graphics.drawable.ColorDrawable
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity() {

    private lateinit var webContainer: FrameLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var topBar: LinearLayout
    private lateinit var hubBar: HorizontalScrollView
    private lateinit var bottomNav: LinearLayout
    private lateinit var bottomDivider: View
    private lateinit var splashOverlay: LinearLayout
    private lateinit var btnQualityMode: TextView
    private lateinit var btnPip: TextView
    private lateinit var btnShield: LinearLayout
    private lateinit var txtShieldCount: TextView
    private lateinit var quickActionBar: HorizontalScrollView
    private lateinit var qaSpeed: TextView
    private lateinit var qaLoop: TextView
    private lateinit var qaTimer: TextView
    private lateinit var qaFocus: TextView
    private lateinit var qaLock: TextView
    private lateinit var touchLockOverlay: FrameLayout
    private lateinit var navHome: TextView
    private lateinit var navAnime: TextView
    private lateinit var navLibrary: TextView
    private lateinit var navSettings: TextView
    private lateinit var navHomeIcon: ImageView
    private lateinit var navAnimeIcon: ImageView
    private lateinit var navLibraryIcon: ImageView
    private lateinit var navSettingsIcon: ImageView
    private lateinit var webView: BackgroundWebView

    private var adBlockEnabled = true
    private var autoMaxQuality = true
    private var desktopMode = false
    private var dataSaverMode = false
    private var backgroundAudioEnabled = true
    private var autoPipOnHome = false
    private var isInPipMode = false
    private var pipIsPlaying = true
    private var pipUserPaused = false
    private var pipAspectNum = 16
    private var pipAspectDen = 9
    private var focusModeEnabled = false
    private var showQuickBar = false
    private var touchLocked = false
    private var playbackSpeed = 1.0f
    private var loopEnabled = false
    private val blockedCount = AtomicInteger(0)
    private var lastShieldUiUpdate = 0L

    // Sleep Timer
    private var sleepTimer: CountDownTimer? = null
    private var sleepRemainingMinutes = 0

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val dbExecutor = Executors.newSingleThreadExecutor()
    private val bgResumeRunnables = mutableListOf<Runnable>()

    private val ACTION_PIP_CONTROL = "id.ryuuan.metube.ACTION_PIP_CONTROL"
    private val EXTRA_PIP_CMD = "pip_cmd"
    private val PIP_CMD_PLAY_PAUSE = "play_pause"
    private val PIP_CMD_SEEK_BACK = "seek_back"
    private val PIP_CMD_SEEK_FWD = "seek_fwd"

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.getStringExtra(EXTRA_PIP_CMD)) {
                PIP_CMD_PLAY_PAUSE -> {
                    val targetPlay = !pipIsPlaying
                    pipIsPlaying = targetPlay
                    pipUserPaused = !targetPlay
                    webView.onResume()
                    webView.resumeTimers()
                    val js = if (targetPlay) {
                        "(function(){window.__metubeUserPaused=false;window.__metubeWasPlaying=true;const v=document.querySelector('video');if(v&&v.paused)v.play().catch(function(){});})();"
                    } else {
                        "(function(){window.__metubeUserPaused=true;window.__metubeWasPlaying=false;const v=document.querySelector('video');if(v&&!v.paused)v.pause();})();"
                    }
                    webView.evaluateJavascript(js, null)
                    updatePipParams()
                }
                PIP_CMD_SEEK_BACK -> seekVideoBy(-10)
                PIP_CMD_SEEK_FWD -> seekVideoBy(10)
            }
        }
    }

    private val mediaCommandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val cmd = intent?.getStringExtra(BackgroundAudioService.EXTRA_COMMAND) ?: return
            when (cmd) {
                BackgroundAudioService.CMD_PLAY -> {
                    webView.onResume()
                    webView.resumeTimers()
                    webView.evaluateJavascript(
                        "(function(){window.__metubeWasPlaying=true;const v=document.querySelector('video');if(v&&v.paused)v.play().catch(function(){});})();",
                        null
                    )
                }
                BackgroundAudioService.CMD_PAUSE -> {
                    webView.evaluateJavascript(
                        "(function(){window.__metubeWasPlaying=false;const v=document.querySelector('video');if(v&&!v.paused)v.pause();})();",
                        null
                    )
                }
                BackgroundAudioService.CMD_SEEK_BACK -> seekVideoBy(-10)
                BackgroundAudioService.CMD_SEEK_FWD -> seekVideoBy(10)
                BackgroundAudioService.CMD_STOP -> {
                    webView.evaluateJavascript(
                        "(function(){window.__metubeWasPlaying=false;const v=document.querySelector('video');if(v&&!v.paused)v.pause();})();",
                        null
                    )
                    releaseWakeLock()
                }
            }
        }
    }

    // State fullscreen video
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var fullscreenContainer: FrameLayout? = null
    private var fsLockBtn: ImageButton? = null
    private var fsLockOverlay: FrameLayout? = null
    private var fsGestureHud: LinearLayout? = null
    private var fsGestureLabel: TextView? = null
    private var fsGestureProgress: ProgressBar? = null
    private var fsGestureHideRunnable: Runnable? = null
    private var originalScreenBrightness: Float = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    private var originalOrientation: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    private val mobileUrl = "https://m.youtube.com"
    private val desktopUrl = "https://www.youtube.com"
    private val desktopUA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private lateinit var defaultMobileUA: String

    // Subclass WebView agar audio tetap jalan saat keluar aplikasi / layar mati
    inner class BackgroundWebView(context: Context) : WebView(context) {
        override fun onWindowVisibilityChanged(visibility: Int) {
            val keepVisible = backgroundAudioEnabled || isInPipMode ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode)
            if (keepVisible && visibility != View.VISIBLE) {
                super.onWindowVisibilityChanged(View.VISIBLE)
            } else {
                super.onWindowVisibilityChanged(visibility)
            }
        }

        override fun dispatchWindowVisibilityChanged(visibility: Int) {
            val keepVisible = backgroundAudioEnabled || isInPipMode ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode)
            if (keepVisible && visibility != View.VISIBLE) {
                super.dispatchWindowVisibilityChanged(View.VISIBLE)
            } else {
                super.dispatchWindowVisibilityChanged(visibility)
            }
        }
    }

    // Container fullscreen dengan gesture swipe vertikal: kiri = kecerahan, kanan = volume
    inner class FullscreenGestureLayout(context: Context) : FrameLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        private var startX = 0f
        private var startY = 0f
        private var isDragging = false
        private var isLeftSide = false
        private var startBrightness = 0.5f
        private var startVolRatio = 0.5f
        private var maxVol = 15

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (touchLocked || ev.pointerCount > 1) {
                isDragging = false
                return super.dispatchTouchEvent(ev)
            }
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = ev.x
                    startY = ev.y
                    isDragging = false
                    isLeftSide = startX < (width / 2f)
                    val curBr = window.attributes.screenBrightness
                    startBrightness = if (curBr >= 0f) curBr else 0.5f
                    maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    startVolRatio = curVol.toFloat() / maxVol.toFloat()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - startX
                    val dy = ev.y - startY
                    if (!isDragging && abs(dy) > touchSlop * 2f && abs(dy) > abs(dx) * 1.4f && height > 0) {
                        isDragging = true
                        // Batalkan sentuhan ke video player agar tidak dianggap klik/pause
                        val cancel = MotionEvent.obtain(ev)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                    }
                    if (isDragging && height > 0) {
                        val delta = -dy / (height * 0.72f)
                        if (isLeftSide) {
                            val newBr = (startBrightness + delta).coerceIn(0.02f, 1.0f)
                            val lp = window.attributes
                            lp.screenBrightness = newBr
                            window.attributes = lp
                            val pct = (newBr * 100).toInt()
                            showFullscreenGestureHud("Kecerahan $pct%", pct)
                        } else {
                            val newRatio = (startVolRatio + delta).coerceIn(0f, 1f)
                            val newVol = (newRatio * maxVol).toInt().coerceIn(0, maxVol)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVol, 0)
                            val pct = (newVol * 100) / maxVol
                            showFullscreenGestureHud("Volume $pct%", pct)
                        }
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDragging) {
                        isDragging = false
                        scheduleHideFullscreenGestureHud()
                        return true
                    }
                }
            }
            return super.dispatchTouchEvent(ev)
        }
    }

    private fun showFullscreenGestureHud(label: String, percent: Int) {
        fsGestureHideRunnable?.let { mainHandler.removeCallbacks(it) }
        fsGestureLabel?.text = label
        fsGestureProgress?.progress = percent.coerceIn(0, 100)
        fsGestureHud?.apply {
            animate().cancel()
            alpha = 1f
            visibility = View.VISIBLE
        }
    }

    private fun scheduleHideFullscreenGestureHud() {
        fsGestureHideRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            fsGestureHud?.animate()
                ?.alpha(0f)
                ?.setDuration(220L)
                ?.withEndAction { fsGestureHud?.visibility = View.GONE }
                ?.start()
        }
        fsGestureHideRunnable = r
        mainHandler.postDelayed(r, 850L)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        window.statusBarColor = Color.parseColor("#0F0F16")
        window.navigationBarColor = Color.parseColor("#0F0F16")

        CookieManager.getInstance().setAcceptCookie(true)

        webContainer = findViewById(R.id.webContainer)
        progressBar = findViewById(R.id.progressBar)
        topBar = findViewById(R.id.topBar)
        hubBar = findViewById(R.id.hubBar)
        bottomNav = findViewById(R.id.bottomNav)
        bottomDivider = findViewById(R.id.bottomDivider)
        splashOverlay = findViewById(R.id.splashOverlay)
        btnQualityMode = findViewById(R.id.btnQualityMode)
        btnPip = findViewById(R.id.btnPip)
        btnShield = findViewById(R.id.btnShield)
        txtShieldCount = findViewById(R.id.txtShieldCount)
        quickActionBar = findViewById(R.id.quickActionBar)
        qaSpeed = findViewById(R.id.qaSpeed)
        qaLoop = findViewById(R.id.qaLoop)
        qaTimer = findViewById(R.id.qaTimer)
        qaFocus = findViewById(R.id.qaFocus)
        qaLock = findViewById(R.id.qaLock)
        touchLockOverlay = findViewById(R.id.touchLockOverlay)
        navHome = findViewById(R.id.navHome)
        navAnime = findViewById(R.id.navAnime)
        navLibrary = findViewById(R.id.navLibrary)
        navSettings = findViewById(R.id.navSettings)
        navHomeIcon = findViewById(R.id.navHomeIcon)
        navAnimeIcon = findViewById(R.id.navAnimeIcon)
        navLibraryIcon = findViewById(R.id.navLibraryIcon)
        navSettingsIcon = findViewById(R.id.navSettingsIcon)

        val prefs = getSharedPreferences("metube_prefs", Context.MODE_PRIVATE)
        focusModeEnabled = prefs.getBoolean("focus_mode", false)
        showQuickBar = prefs.getBoolean("show_quick_bar", false)
        quickActionBar.visibility = if (showQuickBar) View.VISIBLE else View.GONE

        // Animasi fade-out Splash Screen setelah 1.0 detik
        mainHandler.postDelayed({
            splashOverlay.animate()
                .alpha(0f)
                .setDuration(380)
                .withEndAction {
                    splashOverlay.visibility = View.GONE
                    showWelcomeIfFirstRun()
                }
                .start()
        }, 1000L)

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

        findViewById<ImageButton>(R.id.btnReload).setOnClickListener { webView.reload() }
        btnPip.setOnClickListener { openFloatingOrPip() }
        btnQualityMode.setOnClickListener { showQualityDialog() }
        findViewById<ImageButton>(R.id.btnMenu).setOnClickListener { showMainMenu() }

        // Hub Hiburan & Anime Resmi Gratis
        findViewById<TextView>(R.id.chipHome).setOnClickListener {
            highlightNav(0)
            webView.loadUrl(if (desktopMode) desktopUrl else mobileUrl)
        }
        findViewById<TextView>(R.id.chipMuse).setOnClickListener {
            highlightNav(1)
            webView.loadUrl("https://www.youtube.com/@MuseIndonesia")
        }
        findViewById<TextView>(R.id.chipAniOne).setOnClickListener {
            highlightNav(1)
            webView.loadUrl("https://www.youtube.com/@AniOneAsia")
        }
        findViewById<TextView>(R.id.chipLofi).setOnClickListener {
            webView.loadUrl("https://www.youtube.com/results?search_query=lofi+hip+hop+radio+live")
        }
        findViewById<TextView>(R.id.chipMusik).setOnClickListener {
            webView.loadUrl("https://www.youtube.com/results?search_query=musik+trending+indonesia")
        }
        findViewById<TextView>(R.id.chipPodcast).setOnClickListener {
            webView.loadUrl("https://www.youtube.com/results?search_query=podcast+indonesia+terbaru")
        }
        findViewById<TextView>(R.id.chipBookmarks).setOnClickListener {
            highlightNav(2)
            showLibraryDialog()
        }

        // Live Ad-Block Shield Badge
        btnShield.setOnClickListener {
            Toast.makeText(
                this,
                if (adBlockEnabled) "Ad-Block AKTIF • ${blockedCount.get()} iklan/tracker diblokir sesi ini"
                else "Ad-Block sedang dimatikan",
                Toast.LENGTH_SHORT
            ).show()
            showMainMenu()
        }

        // Quick-Action Bar (sekali tap tanpa buka menu)
        qaSpeed.setOnClickListener { showSpeedAndLoopDialog() }
        qaLoop.setOnClickListener {
            loopEnabled = !loopEnabled
            injectEnhancements(webView)
            updateQuickBarState()
            Toast.makeText(this, "Auto-Loop ${if (loopEnabled) "AKTIF" else "dimatikan"}", Toast.LENGTH_SHORT).show()
        }
        findViewById<TextView>(R.id.qaSeekBack).setOnClickListener { seekVideoBy(-10) }
        findViewById<TextView>(R.id.qaSeekFwd).setOnClickListener { seekVideoBy(10) }
        findViewById<TextView>(R.id.qaSeek30).setOnClickListener { seekVideoBy(30) }
        qaTimer.setOnClickListener { showSleepTimerDialog() }
        qaFocus.setOnClickListener { toggleFocusMode() }
        qaLock.setOnClickListener { setTouchLock(true) }
        findViewById<TextView>(R.id.qaSave).setOnClickListener { promptSaveCurrentBookmark() }

        // Overlay Kunci Layar (Touch Lock)
        findViewById<LinearLayout>(R.id.btnUnlockPill).setOnClickListener { setTouchLock(false) }

        // Bottom Navigation Bar (vector icon wraps)
        findViewById<LinearLayout>(R.id.navHomeWrap).setOnClickListener {
            highlightNav(0)
            webView.loadUrl(if (desktopMode) desktopUrl else mobileUrl)
        }
        findViewById<LinearLayout>(R.id.navAnimeWrap).setOnClickListener {
            highlightNav(1)
            showAnimeHubDialog()
        }
        findViewById<LinearLayout>(R.id.navLibraryWrap).setOnClickListener {
            highlightNav(2)
            showLibraryDialog()
        }
        findViewById<LinearLayout>(R.id.navSettingsWrap).setOnClickListener {
            highlightNav(3)
            showMainMenu()
        }

        updateQualityBadge()
        updateShieldBadge(force = true)
        updateQuickBarState()
        dbExecutor.execute {
            MeTubeDatabase.migrateFromLegacyPrefsIfNeeded(this)
        }
        requestNotificationPermissionIfNeeded()
        ContextCompat.registerReceiver(
            this,
            mediaCommandReceiver,
            IntentFilter(BackgroundAudioService.ACTION_MEDIA_COMMAND),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ContextCompat.registerReceiver(
            this,
            pipActionReceiver,
            IntentFilter(ACTION_PIP_CONTROL),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val startUrl = intent?.dataString ?: mobileUrl
        webView.loadUrl(startUrl)

        // Cek pembaruan otomatis secara senyap (hanya muncul popup jika ada versi lebih baru)
        Handler(Looper.getMainLooper()).postDelayed({
            if (!isFinishing && !isDestroyed) {
                AppUpdater.checkForUpdate(this, silentIfUpToDate = true)
            }
        }, 3500L)
    }

    private fun highlightNav(activeIndex: Int) {
        val activeColor = Color.parseColor("#FF4D6A")
        val inactiveColor = Color.parseColor("#94A3B8")
        val texts = listOf(navHome, navAnime, navLibrary, navSettings)
        val icons = listOf(navHomeIcon, navAnimeIcon, navLibraryIcon, navSettingsIcon)
        texts.forEachIndexed { idx, tv ->
            val col = if (idx == activeIndex) activeColor else inactiveColor
            tv.setTextColor(col)
            tv.setTypeface(null, if (idx == activeIndex) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            icons[idx].setColorFilter(col)
        }
    }

    private fun setChromeVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.GONE
        topBar.visibility = v
        hubBar.visibility = v
        quickActionBar.visibility = if (visible && showQuickBar) View.VISIBLE else View.GONE
        bottomNav.visibility = v
        bottomDivider.visibility = v
        if (!visible) progressBar.visibility = View.GONE
    }

    private fun updateShieldBadge(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastShieldUiUpdate < 600L) return
        lastShieldUiUpdate = now
        val count = blockedCount.get()
        mainHandler.post {
            if (!isDestroyed && !isFinishing) {
                txtShieldCount.text = if (adBlockEnabled) "$count" else "OFF"
                txtShieldCount.setTextColor(
                    Color.parseColor(if (adBlockEnabled) "#34D399" else "#94A3B8")
                )
            }
        }
    }

    private fun updateQuickBarState() {
        qaSpeed.text = "${playbackSpeed}x"
        val speedActive = kotlin.math.abs(playbackSpeed - 1.0f) > 0.05f
        qaSpeed.setBackgroundResource(if (speedActive) R.drawable.bg_quick_btn_active else R.drawable.bg_quick_btn)
        qaSpeed.setTextColor(Color.parseColor(if (speedActive) "#FF6B84" else "#E2E8F0"))

        qaLoop.setBackgroundResource(if (loopEnabled) R.drawable.bg_quick_btn_active else R.drawable.bg_quick_btn)
        qaLoop.setTextColor(Color.parseColor(if (loopEnabled) "#FF6B84" else "#E2E8F0"))

        val timerOn = sleepRemainingMinutes > 0
        qaTimer.text = if (timerOn) "${sleepRemainingMinutes}m" else "Timer"
        qaTimer.setBackgroundResource(if (timerOn) R.drawable.bg_quick_btn_active else R.drawable.bg_quick_btn)
        qaTimer.setTextColor(Color.parseColor(if (timerOn) "#FF6B84" else "#E2E8F0"))

        qaFocus.setBackgroundResource(if (focusModeEnabled) R.drawable.bg_quick_btn_active else R.drawable.bg_quick_btn)
        qaFocus.setTextColor(Color.parseColor(if (focusModeEnabled) "#FF6B84" else "#E2E8F0"))

        qaLock.setBackgroundResource(if (touchLocked) R.drawable.bg_quick_btn_active else R.drawable.bg_quick_btn)
    }

    private fun seekVideoBy(seconds: Int) {
        val js = "(function(){const v=document.querySelector('video');if(!v)return;v.currentTime=Math.max(0,(v.currentTime||0)+($seconds));})();"
        webView.evaluateJavascript(js, null)
        val sign = if (seconds > 0) "+${seconds}d" else "${seconds}d"
        Toast.makeText(this, "Lompat $sign", Toast.LENGTH_SHORT).show()
    }

    private fun setTouchLock(lock: Boolean) {
        touchLocked = lock
        if (customView != null) {
            fsLockOverlay?.visibility = if (lock) View.VISIBLE else View.GONE
            fsLockBtn?.visibility = if (lock) View.GONE else View.VISIBLE
            touchLockOverlay.visibility = View.GONE
        } else {
            touchLockOverlay.visibility = if (lock) View.VISIBLE else View.GONE
            fsLockOverlay?.visibility = View.GONE
        }
        updateQuickBarState()
        Toast.makeText(
            this,
            if (lock) "Layar dikunci agar tidak kepencet" else "Kunci layar dibuka",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun toggleFocusMode() {
        focusModeEnabled = !focusModeEnabled
        getSharedPreferences("metube_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("focus_mode", focusModeEnabled)
            .apply()
        injectFocusModeCss(webView)
        updateQuickBarState()
        Toast.makeText(
            this,
            if (focusModeEnabled) "Mode Fokus AKTIF (Shorts disembunyikan)" else "Mode Fokus dimatikan",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun injectFocusModeCss(view: WebView?) {
        if (view == null) return
        val js = if (focusModeEnabled) {
            """
            (function() {
                if (document.getElementById('metube-focus-css')) return;
                const st = document.createElement('style');
                st.id = 'metube-focus-css';
                st.textContent = `
                    ytm-reel-shelf-renderer,
                    ytd-reel-shelf-renderer,
                    ytm-rich-section-renderer:has(a[href*="/shorts/"]),
                    ytm-pivot-bar-item-renderer:has(.pivot-shorts),
                    ytd-guide-entry-renderer:has(a[title="Shorts"]),
                    ytd-mini-guide-entry-renderer[aria-label="Shorts"],
                    a[href="/shorts/"] {
                        display: none !important;
                    }
                `;
                (document.head || document.documentElement).appendChild(st);
            })();
            """.trimIndent()
        } else {
            "(function(){const s=document.getElementById('metube-focus-css');if(s)s.remove();})();"
        }
        view.evaluateJavascript(js, null)
    }

    private fun showWelcomeIfFirstRun() {
        val prefs = getSharedPreferences("metube_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("seen_welcome_250", false)) return
        prefs.edit().putBoolean("seen_welcome_250", true).apply()
        val msg = """
            Selamat datang di MeTube By Ryuuan v2.5.0!

            Fitur utama yang langsung bisa kamu pakai:
            • Perisai Hijau (atas): Jumlah iklan terblokir otomatis
            • Bar Cepat (bawah video): Speed, Loop, -10s/+10s/+30s, Timer, Fokus & Kunci Layar
            • Tombol PiP: Jendela mengambang fleksibel
            • Audio Latar: Tetap jalan meski keluar aplikasi
            • Tab Kontrol: Buka Control Center modern
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("MeTube By Ryuuan v2.5.0")
            .setMessage(msg)
            .setPositiveButton("Mantap, Mulai!") { _, _ -> }
            .setNeutralButton("Buka Kontrol") { _, _ -> showMainMenu() }
            .show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val url = intent.dataString
        if (!url.isNullOrBlank()) {
            FloatingPlayerService.stop(this)
            webView.loadUrl(url)
        }
    }

    override fun onResume() {
        super.onResume()
        cancelPendingBgResumes()
        BackgroundAudioService.stop(this)
        releaseWakeLock()
        val inPipNow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode
        isInPipMode = inPipNow
        webView.evaluateJavascript(
            "window.__metubeLeavingTs = 0; window.__metubeInPip = ${if (inPipNow) "true" else "false"};",
            null
        )
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        val inPip = isInPipMode || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode)
        if (inPip || backgroundAudioEnabled) {
            keepPlaybackAliveInBackground(inPip)
        } else {
            webView.onPause()
        }
    }

    override fun onStop() {
        super.onStop()
        val inPip = isInPipMode || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode)
        if (inPip || backgroundAudioEnabled) {
            keepPlaybackAliveInBackground(inPip)
        }
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(mediaCommandReceiver)
        } catch (_: Exception) {}
        try {
            unregisterReceiver(pipActionReceiver)
        } catch (_: Exception) {}
        cancelPendingBgResumes()
        sleepTimer?.cancel()
        dbExecutor.shutdown()
        BackgroundAudioService.stop(this)
        releaseWakeLock()
        try {
            webContainer.removeAllViews()
            webView.stopLoading()
            webView.destroy()
        } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun keepPlaybackAliveInBackground(inPip: Boolean) {
        if (backgroundAudioEnabled || inPip) acquireWakeLock()
        webView.onResume()
        webView.resumeTimers()
        webView.evaluateJavascript(
            "(function(){window.__metubeLeavingTs=Date.now();window.__metubeBgEnabled=${if (backgroundAudioEnabled) "true" else "false"};window.__metubeInPip=${if (inPip) "true" else "false"};var v=document.querySelector('video');if(v&&!v.paused&&!v.ended){window.__metubeWasPlaying=true;return 'PLAYING';}return window.__metubeWasPlaying?'WAS_PLAYING':'PAUSED';})();"
        ) { state ->
            val clean = state?.replace("\"", "")?.trim() ?: ""
            val shouldRunService = backgroundAudioEnabled && !inPip && (clean == "PLAYING" || clean == "WAS_PLAYING")
            if (shouldRunService) {
                BackgroundAudioService.start(this, webView.title)
            }
        }
        scheduleBgResume(180L)
        scheduleBgResume(550L)
        scheduleBgResume(1100L)
    }

    private fun scheduleBgResume(delayMs: Long) {
        val r = Runnable {
            val inPipNow = isInPipMode || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode)
            if (!isDestroyed && !isFinishing && (backgroundAudioEnabled || inPipNow) && !pipUserPaused) {
                webView.onResume()
                webView.resumeTimers()
                resumeVideoIfWasPlaying()
            }
        }
        bgResumeRunnables.add(r)
        mainHandler.postDelayed(r, delayMs)
    }

    private fun cancelPendingBgResumes() {
        for (r in bgResumeRunnables) {
            mainHandler.removeCallbacks(r)
        }
        bgResumeRunnables.clear()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }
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
        isInPipMode = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            pipUserPaused = false
            setChromeVisible(false)
            fsLockBtn?.visibility = View.GONE
            fsLockOverlay?.visibility = View.GONE
            fsGestureHud?.visibility = View.GONE
            if (customView == null) {
                setPipVideoCss(true)
            } else {
                webView.evaluateJavascript("window.__metubeInPip=true;window.__metubeLeavingTs=Date.now();window.__metubeUserPaused=false;", null)
            }
            webView.onResume()
            webView.resumeTimers()
            acquireWakeLock()
            updatePipParams()
            // Pastikan video tetap lanjut setelah animasi masuk PiP selesai
            mainHandler.postDelayed({ if (isInPipMode && !pipUserPaused) resumeVideoIfPaused() }, 150L)
            mainHandler.postDelayed({ if (isInPipMode && !pipUserPaused) resumeVideoIfPaused() }, 450L)
            mainHandler.postDelayed({ if (isInPipMode && !pipUserPaused) resumeVideoIfPaused() }, 950L)
        } else {
            webView.evaluateJavascript("window.__metubeInPip=false;window.__metubeUserPaused=false;", null)
            setPipVideoCss(false)
            if (customView != null) {
                fsLockBtn?.visibility = View.VISIBLE
            } else {
                setChromeVisible(true)
            }
            // Jika user menutup PiP dengan tombol X (bukan expand) & bg audio mati, hentikan video
            mainHandler.postDelayed({
                val resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                if (!resumed && !backgroundAudioEnabled && !isInPipMode) {
                    webView.evaluateJavascript(
                        "(function(){window.__metubeWasPlaying=false;const v=document.querySelector('video');if(v&&!v.paused)v.pause();})();",
                        null
                    )
                    releaseWakeLock()
                }
            }, 300L)
        }
    }

    private fun setPipVideoCss(enable: Boolean) {
        val js = if (enable) {
            """
            (function() {
                window.__metubeInPip = true;
                window.__metubeLeavingTs = Date.now();
                window.__metubeUserPaused = false;
                let st = document.getElementById('metube-pip-css');
                if (!st) {
                    st = document.createElement('style');
                    st.id = 'metube-pip-css';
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
                const v = document.querySelector('video');
                if (v && v.paused && !v.ended && !window.__metubeUserPaused) {
                    window.__metubeWasPlaying = true;
                    v.play().catch(function(){});
                }
            })();
            """.trimIndent()
        } else {
            """
            (function() {
                window.__metubeInPip = false;
                const st = document.getElementById('metube-pip-css');
                if (st) st.remove();
                window.dispatchEvent(new Event('resize'));
            })();
            """.trimIndent()
        }
        webView.evaluateJavascript(js, null)
    }

    private fun resumeVideoIfPaused() {
        webView.evaluateJavascript(
            "(function(){const v=document.querySelector('video');if(v&&v.paused&&!v.ended&&!window.__metubeUserPaused){v.play().catch(function(){});}})();",
            null
        )
    }

    private fun resumeVideoIfWasPlaying() {
        webView.evaluateJavascript(
            "(function(){const v=document.querySelector('video');if(v&&v.paused&&!v.ended&&window.__metubeWasPlaying&&!window.__metubeUserPaused){v.play().catch(function(){});}})();",
            null
        )
    }

    private fun buildPipActions(): List<RemoteAction> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList()
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        fun makeAction(reqCode: Int, cmd: String, iconRes: Int, title: String): RemoteAction {
            val intent = Intent(ACTION_PIP_CONTROL).apply {
                setPackage(packageName)
                putExtra(EXTRA_PIP_CMD, cmd)
            }
            val pi = PendingIntent.getBroadcast(this, reqCode, intent, flags)
            return RemoteAction(Icon.createWithResource(this, iconRes), title, title, pi)
        }
        val playPauseIcon = if (pipIsPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseTitle = if (pipIsPlaying) "Jeda" else "Putar"
        return listOf(
            makeAction(201, PIP_CMD_SEEK_BACK, android.R.drawable.ic_media_rew, "Mundur 10d"),
            makeAction(202, PIP_CMD_PLAY_PAUSE, playPauseIcon, playPauseTitle),
            makeAction(203, PIP_CMD_SEEK_FWD, android.R.drawable.ic_media_ff, "Maju 10d")
        )
    }

    private fun buildPipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(pipAspectNum, pipAspectDen))
            .setActions(buildPipActions())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setSeamlessResizeEnabled(true)
            builder.setAutoEnterEnabled(autoPipOnHome)
        }
        return builder.build()
    }

    private fun updatePipParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val params = buildPipParams() ?: return
            setPictureInPictureParams(params)
        } catch (_: Exception) {}
    }

    private fun openFloatingOrPip() {
        val currentUrl = webView.url ?: ""
        val probeJs = "(function(){const v=document.querySelector('video');if(!v)return 'NO_VIDEO';return Math.floor(v.currentTime||0).toString();})();"
        webView.evaluateJavascript(probeJs) { raw ->
            val clean = raw?.replace("\"", "")?.trim() ?: "NO_VIDEO"
            if (clean == "NO_VIDEO" && !currentUrl.contains("/watch") && !currentUrl.contains("/shorts/")) {
                Toast.makeText(this, "Putar video dulu sebelum buka Pop-up", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            val startSec = clean.toIntOrNull() ?: 0
            val canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
            if (canOverlay) {
                if (customView != null) {
                    exitVideoFullscreen()
                }
                webView.evaluateJavascript(
                    "(function(){window.__metubeWasPlaying=false;const v=document.querySelector('video');if(v&&!v.paused)v.pause();})();",
                    null
                )
                FloatingPlayerService.start(this, currentUrl, startSec, webView.title)
                Toast.makeText(this, "Pop-up aktif — kamu bebas scroll aplikasi lain!", Toast.LENGTH_SHORT).show()
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Mode Pop-up (GoTube Style)")
                    .setMessage("Izinkan MeTube tampil di atas aplikasi lain agar pop-up bisa digeser, diubah ukurannya, dan tetap jalan sambil browsing.")
                    .setPositiveButton("Izinkan Overlay") { _, _ ->
                        try {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                            startActivity(intent)
                        } catch (_: Exception) {
                            enterPipMode()
                        }
                    }
                    .setNegativeButton("Pakai PiP Bawaan") { _, _ -> enterPipMode() }
                    .show()
            }
        }
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, "Fitur Pop-up (PiP) butuh Android 8.0+", Toast.LENGTH_SHORT).show()
            return
        }

        // Cek keberadaan video, status play, dan rasio asli (16:9 / 9:16 Shorts)
        val probeJs = "(function(){const v=document.querySelector('video');if(!v)return 'NO_VIDEO';const w=v.videoWidth||16;const h=v.videoHeight||9;const p=(!v.paused&&!v.ended)?'1':'0';window.__metubeInPip=true;window.__metubeLeavingTs=Date.now();window.__metubeUserPaused=false;if(p==='1'){window.__metubeWasPlaying=true;}return w+':'+h+':'+p;})();"
        webView.evaluateJavascript(probeJs) { raw ->
            val clean = raw?.replace("\"", "")?.trim() ?: "NO_VIDEO"
            if (clean == "NO_VIDEO") {
                Toast.makeText(this, "Putar video dulu sebelum buka Pop-up", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            val parts = clean.split(":")
            var vw = parts.getOrNull(0)?.toFloatOrNull() ?: 16f
            var vh = parts.getOrNull(1)?.toFloatOrNull() ?: 9f
            if (vw <= 0f || vh <= 0f) { vw = 16f; vh = 9f }
            pipIsPlaying = parts.getOrNull(2) != "0"
            pipUserPaused = false

            // Android PiP mengizinkan rasio antara 0.42 (vertikal) s/d 2.39 (lebar)
            val r = (vw / vh).coerceIn(0.45f, 2.35f)
            pipAspectNum = (r * 1000).toInt().coerceAtLeast(450)
            pipAspectDen = 1000

            try {
                isInPipMode = true
                if (customView == null) {
                    setPipVideoCss(true)
                }
                val params = buildPipParams() ?: return@evaluateJavascript
                val entered = enterPictureInPictureMode(params)
                if (!entered) {
                    isInPipMode = false
                    webView.evaluateJavascript("window.__metubeInPip=false;", null)
                    setPipVideoCss(false)
                    Toast.makeText(this, "Gagal membuka jendela mengambang", Toast.LENGTH_SHORT).show()
                } else {
                    webView.onResume()
                    webView.resumeTimers()
                    mainHandler.postDelayed({ if (isInPipMode && !pipUserPaused) resumeVideoIfPaused() }, 200L)
                }
            } catch (_: Exception) {
                isInPipMode = false
                webView.evaluateJavascript("window.__metubeInPip=false;", null)
                setPipVideoCss(false)
                Toast.makeText(this, "Pop-up PiP tidak tersedia di perangkat ini", Toast.LENGTH_SHORT).show()
            }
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
                wakeLock?.acquire(2 * 60 * 60 * 1000L)
            }
        } catch (_: Exception) {
        }
        try {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "MeTube::BackgroundWifi")
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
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
        try {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        } catch (_: Exception) {
        }
    }

    private fun injectBackgroundGuard(view: WebView?) {
        if (view == null) return
        val bgFlag = if (backgroundAudioEnabled) "true" else "false"
        val js = """
            (function() {
                window.__metubeBgEnabled = $bgFlag;
                if (typeof window.__metubeInPip === 'undefined') window.__metubeInPip = false;
                if (typeof window.__metubeUserPaused === 'undefined') window.__metubeUserPaused = false;
                if (window.__metubeBgGuard) return;
                window.__metubeBgGuard = true;
                window.__metubeWasPlaying = false;
                window.__metubeLeavingTs = 0;

                const isKeepAlive = function() {
                    return !!(window.__metubeBgEnabled || window.__metubeInPip);
                };

                try {
                    const blockWhenBg = function(e) {
                        if (isKeepAlive()) {
                            e.stopImmediatePropagation();
                        }
                    };
                    const origHidden = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden');
                    const origVis = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');
                    const origWkHidden = Object.getOwnPropertyDescriptor(Document.prototype, 'webkitHidden');
                    const origWkVis = Object.getOwnPropertyDescriptor(Document.prototype, 'webkitVisibilityState');
                    Object.defineProperty(document, 'hidden', {
                        get: function() { return isKeepAlive() ? false : (origHidden && origHidden.get ? origHidden.get.call(document) : false); },
                        configurable: true
                    });
                    Object.defineProperty(document, 'webkitHidden', {
                        get: function() { return isKeepAlive() ? false : (origWkHidden && origWkHidden.get ? origWkHidden.get.call(document) : false); },
                        configurable: true
                    });
                    Object.defineProperty(document, 'visibilityState', {
                        get: function() { return isKeepAlive() ? 'visible' : (origVis && origVis.get ? origVis.get.call(document) : 'visible'); },
                        configurable: true
                    });
                    Object.defineProperty(document, 'webkitVisibilityState', {
                        get: function() { return isKeepAlive() ? 'visible' : (origWkVis && origWkVis.get ? origWkVis.get.call(document) : 'visible'); },
                        configurable: true
                    });
                    document.addEventListener('visibilitychange', blockWhenBg, true);
                    document.addEventListener('webkitvisibilitychange', blockWhenBg, true);
                    window.addEventListener('pagehide', blockWhenBg, true);
                    window.addEventListener('freeze', blockWhenBg, true);
                    window.addEventListener('blur', blockWhenBg, true);

                    document.addEventListener('play', function(e) {
                        if (e.target && e.target.tagName === 'VIDEO') {
                            window.__metubeWasPlaying = true;
                        }
                    }, true);
                    document.addEventListener('playing', function(e) {
                        if (e.target && e.target.tagName === 'VIDEO') {
                            window.__metubeWasPlaying = true;
                        }
                    }, true);
                    document.addEventListener('ended', function(e) {
                        if (e.target && e.target.tagName === 'VIDEO') {
                            window.__metubeWasPlaying = false;
                        }
                    }, true);
                    document.addEventListener('pause', function(e) {
                        const v = e.target;
                        if (!v || v.tagName !== 'VIDEO') return;
                        const justLeft = window.__metubeLeavingTs > 0 && (Date.now() - window.__metubeLeavingTs) < 3500;
                        if (isKeepAlive() && !window.__metubeUserPaused && (justLeft || window.__metubeInPip) && !v.ended) {
                            setTimeout(function() {
                                if (v.paused && !v.ended) {
                                    v.play().catch(function(){});
                                }
                            }, 80);
                        } else {
                            window.__metubeWasPlaying = false;
                        }
                    }, true);
                } catch (err) {}
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    private fun injectEnhancements(view: WebView?) {
        if (view == null) return
        val saverFlag = if (dataSaverMode) "true" else "false"
        val loopFlag = if (loopEnabled) "true" else "false"
        val speedVal = playbackSpeed.toString()
        injectBackgroundGuard(view)
        injectFocusModeCss(view)

        val js = """
            (function() {
                const prevSpeed = window.__metubeSpeed;
                const prevSaver = window.__metubeDataSaver;
                window.__metubeSpeed = $speedVal;
                window.__metubeLoop = $loopFlag;
                window.__metubeDataSaver = $saverFlag;

                // Terapkan kecepatan & loop SEKALI saja saat berubah (tidak spam interval agar suara & video tetap sinkron!)
                try {
                    const v = document.querySelector('video');
                    if (v) {
                        if (prevSpeed !== window.__metubeSpeed || (window.__metubeSpeed !== 1 && Math.abs(v.playbackRate - window.__metubeSpeed) > 0.01)) {
                            v.playbackRate = window.__metubeSpeed;
                        }
                        v.loop = !!window.__metubeLoop;
                    }
                    if (window.__metubeDataSaver && !prevSaver) {
                        const mp = document.getElementById('movie_player');
                        if (mp && typeof mp.setPlaybackQuality === 'function') {
                            mp.setPlaybackQuality('small');
                        }
                    }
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
        wv.setLayerType(View.LAYER_TYPE_HARDWARE, null)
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
                originalScreenBrightness = window.attributes.screenBrightness
                customView = view
                customViewCallback = callback
                setChromeVisible(false)

                val decor = window.decorView as FrameLayout
                fullscreenContainer = FullscreenGestureLayout(this@MainActivity).apply {
                    setBackgroundColor(Color.BLACK)
                    addView(
                        view,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                    // Tombol gembok mengambang di pojok kanan atas saat layar penuh
                    val lockLp = FrameLayout.LayoutParams(
                        (38 * resources.displayMetrics.density).toInt(),
                        (38 * resources.displayMetrics.density).toInt(),
                        Gravity.TOP or Gravity.END
                    ).apply {
                        topMargin = (14 * resources.displayMetrics.density).toInt()
                        marginEnd = (16 * resources.displayMetrics.density).toInt()
                    }
                    fsLockBtn = ImageButton(this@MainActivity).apply {
                        setImageResource(R.drawable.ic_lock)
                        setBackgroundResource(R.drawable.bg_lock_pill)
                        val pad = (9 * resources.displayMetrics.density).toInt()
                        setPadding(pad, pad, pad, pad)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        alpha = 0.72f
                        setOnClickListener { setTouchLock(true) }
                    }
                    addView(fsLockBtn, lockLp)

                    // Overlay kunci layar khusus saat mode layar penuh
                    fsLockOverlay = FrameLayout(this@MainActivity).apply {
                        setBackgroundColor(Color.parseColor("#33000000"))
                        isClickable = true
                        isFocusable = true
                        visibility = View.GONE
                        val pill = LinearLayout(this@MainActivity).apply {
                            setBackgroundResource(R.drawable.bg_lock_pill)
                            gravity = Gravity.CENTER_VERTICAL
                            orientation = LinearLayout.HORIZONTAL
                            val hp = (16 * resources.displayMetrics.density).toInt()
                            val vp = (10 * resources.displayMetrics.density).toInt()
                            setPadding(hp, vp, hp, vp)
                            addView(ImageView(this@MainActivity).apply {
                                setImageResource(R.drawable.ic_lock)
                                setColorFilter(Color.parseColor("#FF6B84"))
                                val sz = (16 * resources.displayMetrics.density).toInt()
                                layoutParams = LinearLayout.LayoutParams(sz, sz)
                            })
                            addView(TextView(this@MainActivity).apply {
                                text = "Layar Terkunci • Ketuk untuk Buka"
                                setTextColor(Color.WHITE)
                                textSize = 12f
                                setTypeface(null, android.graphics.Typeface.BOLD)
                                val lp = LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT
                                )
                                lp.marginStart = (8 * resources.displayMetrics.density).toInt()
                                layoutParams = lp
                            })
                            setOnClickListener { setTouchLock(false) }
                        }
                        val pillLp = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                        ).apply {
                            bottomMargin = (28 * resources.displayMetrics.density).toInt()
                        }
                        addView(pill, pillLp)
                    }
                    addView(
                        fsLockOverlay,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )

                    // Indikator HUD sementara untuk gesture kecerahan & volume
                    fsGestureHud = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setBackgroundResource(R.drawable.bg_lock_pill)
                        val hp = (18 * resources.displayMetrics.density).toInt()
                        val vp = (12 * resources.displayMetrics.density).toInt()
                        setPadding(hp, vp, hp, vp)
                        visibility = View.GONE

                        fsGestureLabel = TextView(this@MainActivity).apply {
                            text = "Volume 50%"
                            setTextColor(Color.WHITE)
                            textSize = 13f
                            setTypeface(null, android.graphics.Typeface.BOLD)
                        }
                        addView(fsGestureLabel)

                        fsGestureProgress = ProgressBar(
                            this@MainActivity,
                            null,
                            android.R.attr.progressBarStyleHorizontal
                        ).apply {
                            max = 100
                            progress = 50
                            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FF4D6A"))
                            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#334155"))
                            val lp = LinearLayout.LayoutParams(
                                (130 * resources.displayMetrics.density).toInt(),
                                (6 * resources.displayMetrics.density).toInt()
                            ).apply {
                                topMargin = (8 * resources.displayMetrics.density).toInt()
                            }
                            layoutParams = lp
                        }
                        addView(fsGestureProgress)
                    }
                    addView(
                        fsGestureHud,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.CENTER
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
                    blockedCount.incrementAndGet()
                    updateShieldBadge()
                    return YouTubeAdBlock.emptyResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url.isNullOrBlank()) return false
                return try {
                    val uri = android.net.Uri.parse(url)
                    val host = uri.host?.lowercase() ?: ""
                    if (host.contains("youtube.com") || host.contains("youtu.be") ||
                        host.contains("google.com") || host.contains("gstatic.com")
                    ) {
                        false
                    } else {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                        true
                    }
                } catch (_: Exception) {
                    false
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (adBlockEnabled) {
                    YouTubeAdBlock.injectEarlyShield(view)
                }
                injectBackgroundGuard(view)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                CookieManager.getInstance().flush()
                if (adBlockEnabled) {
                    YouTubeAdBlock.injectAdBlockerAndQuality(view, autoMaxQuality && !dataSaverMode)
                }
                injectEnhancements(view)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode) {
                    setPipVideoCss(true)
                }
                updateShieldBadge(force = true)
                updateQuickBarState()
                recordHistoryIfVideo(url, view?.title)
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

    private fun updateQualityBadge() {
        when {
            dataSaverMode -> {
                btnQualityMode.text = "HEMAT"
                btnQualityMode.setBackgroundResource(R.drawable.bg_badge_hemat)
            }
            desktopMode -> {
                btnQualityMode.text = "MAX"
                btnQualityMode.setBackgroundResource(R.drawable.bg_badge_hd)
            }
            else -> {
                btnQualityMode.text = "HD"
                btnQualityMode.setBackgroundResource(R.drawable.bg_badge_hd)
            }
        }
    }

    private fun switchDesktopMode(enableDesktop: Boolean) {
        desktopMode = enableDesktop
        if (desktopMode) dataSaverMode = false
        val currentUrl = webView.url ?: mobileUrl
        webView.settings.userAgentString = if (desktopMode) desktopUA else defaultMobileUA
        updateQualityBadge()

        val targetUrl = if (desktopMode) {
            currentUrl.replace("m.youtube.com", "www.youtube.com")
        } else {
            currentUrl.replace("www.youtube.com", "m.youtube.com")
        }
        webView.loadUrl(if (targetUrl.startsWith("http")) targetUrl else if (desktopMode) desktopUrl else mobileUrl)
        val label = if (desktopMode) "Mode Desktop MAX aktif (buka Gear untuk 1080p/2K/4K)" else "Mode Mobile HD aktif"
        Toast.makeText(this, label, Toast.LENGTH_LONG).show()
    }

    private fun showAnimeHubDialog() {
        val options = arrayOf(
            "Muse Indonesia (Anime Gratis Resmi)",
            "Ani-One Asia (Anime Gratis Resmi)",
            "Cari Anime Sub Indo di YouTube"
        )
        AlertDialog.Builder(this)
            .setTitle("Hub Anime Resmi Gratis")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> webView.loadUrl("https://www.youtube.com/@MuseIndonesia")
                    1 -> webView.loadUrl("https://www.youtube.com/@AniOneAsia")
                    2 -> webView.loadUrl("https://www.youtube.com/results?search_query=anime+sub+indo+muse+indonesia")
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun showQualityDialog() {
        val options = arrayOf(
            "Mode Mobile Ringan (HD) ${if (!desktopMode && !dataSaverMode) "✓" else ""}",
            "Mode Desktop MAX (1080p/2K/4K) ${if (desktopMode) "✓" else ""}",
            "Mode Hemat Kuota Ekstra (240p/360p) ${if (dataSaverMode) "✓" else ""}",
            "Auto Kualitas Tertinggi: ${if (autoMaxQuality && !dataSaverMode) "AKTIF" else "Mati"}"
        )
        AlertDialog.Builder(this)
            .setTitle("Resolusi & Kuota — MeTube")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> switchDesktopMode(false)
                    1 -> switchDesktopMode(true)
                    2 -> {
                        dataSaverMode = !dataSaverMode
                        if (dataSaverMode) autoMaxQuality = false
                        updateQualityBadge()
                        injectEnhancements(webView)
                        Toast.makeText(
                            this,
                            if (dataSaverMode) "Mode Hemat Kuota (240p/360p) AKTIF" else "Mode Hemat Kuota dimatikan",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    3 -> {
                        autoMaxQuality = !autoMaxQuality
                        if (autoMaxQuality) dataSaverMode = false
                        updateQualityBadge()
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

    // --- SLEEP TIMER ---
    private fun showSleepTimerDialog() {
        val labels = arrayOf(
            "Matikan Sleep Timer",
            "15 Menit",
            "30 Menit",
            "45 Menit",
            "60 Menit",
            "90 Menit"
        )
        val minutesList = intArrayOf(0, 15, 30, 45, 60, 90)
        val title = if (sleepRemainingMinutes > 0) "Sleep Timer (sisa $sleepRemainingMinutes mnt)" else "Sleep Timer Otomatis"

        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels) { _, which ->
                sleepTimer?.cancel()
                val mins = minutesList[which]
                if (mins == 0) {
                    sleepRemainingMinutes = 0
                    updateQuickBarState()
                    Toast.makeText(this, "Sleep Timer dimatikan", Toast.LENGTH_SHORT).show()
                } else {
                    sleepRemainingMinutes = mins
                    updateQuickBarState()
                    sleepTimer = object : CountDownTimer(mins * 60_000L, 60_000L) {
                        override fun onTick(millisUntilFinished: Long) {
                            sleepRemainingMinutes = ((millisUntilFinished + 59_999L) / 60_000L).toInt()
                            updateQuickBarState()
                        }

                        override fun onFinish() {
                            sleepRemainingMinutes = 0
                            updateQuickBarState()
                            webView.evaluateJavascript(
                                "document.querySelectorAll('video,audio').forEach(m => m.pause());",
                                null
                            )
                            BackgroundAudioService.stop(this@MainActivity)
                            releaseWakeLock()
                            Toast.makeText(
                                this@MainActivity,
                                "Sleep Timer selesai — pemutaran dihentikan",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }.start()
                    Toast.makeText(this, "Sleep Timer diset $mins menit", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // --- SPEED & LOOP ---
    private fun showSpeedAndLoopDialog() {
        val speeds = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f, 3.0f)
        val items = mutableListOf<String>()
        for (s in speeds) {
            val mark = if (kotlin.math.abs(playbackSpeed - s) < 0.05f) " ✓" else ""
            items.add("Kecepatan ${s}x$mark")
        }
        items.add("Auto-Loop / Putar Ulang: ${if (loopEnabled) "AKTIF ✓" else "Mati"}")

        AlertDialog.Builder(this)
            .setTitle("Kecepatan & Putar Ulang")
            .setItems(items.toTypedArray()) { _, which ->
                if (which < speeds.size) {
                    playbackSpeed = speeds[which]
                    injectEnhancements(webView)
                    updateQuickBarState()
                    Toast.makeText(this, "Kecepatan video: ${playbackSpeed}x", Toast.LENGTH_SHORT).show()
                } else {
                    loopEnabled = !loopEnabled
                    injectEnhancements(webView)
                    updateQuickBarState()
                    Toast.makeText(
                        this,
                        "Auto-Loop ${if (loopEnabled) "AKTIF" else "dimatikan"}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    // --- BOOKMARKS, PLAYLIST & RIWAYAT LOKAL (ROOM SQLITE) ---
    private fun formatTimestamp(ts: Long): String {
        return try {
            SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date(ts))
        } catch (_: Exception) {
            ""
        }
    }

    private fun recordHistoryIfVideo(url: String?, rawTitle: String?) {
        if (url.isNullOrBlank()) return
        if (!url.contains("/watch") && !url.contains("/shorts/")) return
        val cleanTitle = (rawTitle ?: "Video MeTube")
            .replace(" - YouTube", "")
            .replace(" - MeTube", "")
            .trim()
            .take(80)
        if (cleanTitle.isEmpty()) return

        dbExecutor.execute {
            try {
                MeTubeDatabase.getInstance(this).dao().upsertHistory(
                    HistoryEntity(
                        url = url,
                        title = cleanTitle,
                        watchedAt = System.currentTimeMillis()
                    )
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun showLibraryDialog() {
        dbExecutor.execute {
            val dao = MeTubeDatabase.getInstance(this).dao()
            val bmCount = dao.countBookmarks()
            val histCount = dao.countHistory()
            val playlistCount = dao.getPlaylists().size
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                val items = arrayOf(
                    "Simpan Video Ini (ke Playlist)",
                    "Playlist & Simpanan ($bmCount video • $playlistCount folder)",
                    "Riwayat Tontonan SQLite ($histCount)",
                    "Cari di Koleksi (Bookmark & Riwayat)"
                )
                AlertDialog.Builder(this)
                    .setTitle("Koleksi MeTube (SQLite)")
                    .setItems(items) { _, which ->
                        when (which) {
                            0 -> promptSaveCurrentBookmark()
                            1 -> showBookmarksDialog()
                            2 -> showHistoryDialog()
                            3 -> showSearchLibraryDialog()
                        }
                    }
                    .setNegativeButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun showHistoryDialog() {
        dbExecutor.execute {
            val list = MeTubeDatabase.getInstance(this).dao().getRecentHistory(500)
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (list.isEmpty()) {
                    AlertDialog.Builder(this)
                        .setTitle("Riwayat Tontonan Lokal")
                        .setMessage("Belum ada riwayat video. Putar video dulu nanti otomatis tersimpan di SQLite.")
                        .setPositiveButton("Oke", null)
                        .show()
                    return@post
                }
                val labels = Array(list.size) { i ->
                    val item = list[i]
                    "${item.title}\n${formatTimestamp(item.watchedAt)}"
                }
                AlertDialog.Builder(this)
                    .setTitle("Riwayat Lokal (${list.size})")
                    .setItems(labels) { _, idx ->
                        webView.loadUrl(list[idx].url)
                    }
                    .setPositiveButton("Cari") { _, _ -> showSearchLibraryDialog() }
                    .setNeutralButton("Hapus Semua") { _, _ ->
                        dbExecutor.execute {
                            MeTubeDatabase.getInstance(this).dao().clearHistory()
                            mainHandler.post {
                                Toast.makeText(this, "Riwayat lokal dibersihkan", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    .setNegativeButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun promptSaveCurrentBookmark() {
        val url = webView.url ?: return
        val title = (webView.title ?: "Video MeTube")
            .replace(" - YouTube", "")
            .replace(" - MeTube", "")
            .trim()
            .take(80)
            .ifBlank { "Video MeTube" }

        dbExecutor.execute {
            val existing = MeTubeDatabase.getInstance(this).dao().getPlaylists()
            val defaults = listOf("Musik", "Anime", "Belajar", "Hiburan", "Lainnya")
            val merged = (existing + defaults).distinct().toMutableList()
            merged.add("+ Buat Playlist Baru...")

            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                AlertDialog.Builder(this)
                    .setTitle("Simpan ke Playlist")
                    .setItems(merged.toTypedArray()) { _, which ->
                        if (which == merged.lastIndex) {
                            promptNewPlaylistAndSave(title, url)
                        } else {
                            saveBookmarkToDb(title, url, merged[which])
                        }
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }
        }
    }

    private fun promptNewPlaylistAndSave(title: String, url: String) {
        val input = EditText(this).apply {
            hint = "Nama playlist baru (mis. Favorit Malam)"
            setSingleLine(true)
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        AlertDialog.Builder(this)
            .setTitle("Buat Playlist Baru")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val name = input.text?.toString()?.trim()?.take(40).orEmpty()
                if (name.isEmpty()) {
                    Toast.makeText(this, "Nama playlist tidak boleh kosong", Toast.LENGTH_SHORT).show()
                } else {
                    saveBookmarkToDb(title, url, name)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun saveBookmarkToDb(title: String, url: String, playlist: String) {
        dbExecutor.execute {
            MeTubeDatabase.getInstance(this).dao().insertBookmark(
                BookmarkEntity(title = title, url = url, playlist = playlist)
            )
            mainHandler.post {
                Toast.makeText(this, "Tersimpan di [$playlist]", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showBookmarksDialog() {
        dbExecutor.execute {
            val dao = MeTubeDatabase.getInstance(this).dao()
            val playlists = dao.getPlaylists()
            val total = dao.countBookmarks()
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (total == 0) {
                    AlertDialog.Builder(this)
                        .setTitle("Playlist & Simpanan")
                        .setMessage("Belum ada video tersimpan. Simpan video yang sedang dibuka sekarang?")
                        .setPositiveButton("Simpan Video Ini") { _, _ -> promptSaveCurrentBookmark() }
                        .setNegativeButton("Tutup", null)
                        .show()
                    return@post
                }
                val options = mutableListOf("Semua Simpanan ($total)")
                options.addAll(playlists)
                AlertDialog.Builder(this)
                    .setTitle("Pilih Playlist")
                    .setItems(options.toTypedArray()) { _, idx ->
                        if (idx == 0) {
                            showBookmarkList(null)
                        } else {
                            showBookmarkList(playlists[idx - 1])
                        }
                    }
                    .setPositiveButton("+ Simpan Ini") { _, _ -> promptSaveCurrentBookmark() }
                    .setNeutralButton("Hapus Semua") { _, _ ->
                        dbExecutor.execute {
                            MeTubeDatabase.getInstance(this).dao().clearBookmarks()
                            mainHandler.post {
                                Toast.makeText(this, "Semua simpanan dihapus", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    .setNegativeButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun showBookmarkList(playlist: String?) {
        dbExecutor.execute {
            val dao = MeTubeDatabase.getInstance(this).dao()
            val list = if (playlist == null) dao.getAllBookmarks() else dao.getBookmarksByPlaylist(playlist)
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (list.isEmpty()) {
                    Toast.makeText(this, "Playlist kosong", Toast.LENGTH_SHORT).show()
                    return@post
                }
                val labels = Array(list.size) { i ->
                    val b = list[i]
                    if (playlist == null) "[${b.playlist}] ${b.title}" else b.title
                }
                val builder = AlertDialog.Builder(this)
                    .setTitle(playlist ?: "Semua Simpanan (${list.size})")
                    .setItems(labels) { _, idx -> webView.loadUrl(list[idx].url) }
                    .setPositiveButton("+ Simpan Ini") { _, _ -> promptSaveCurrentBookmark() }
                    .setNegativeButton("Tutup", null)

                if (playlist != null) {
                    builder.setNeutralButton("Hapus Playlist") { _, _ ->
                        dbExecutor.execute {
                            MeTubeDatabase.getInstance(this).dao().deletePlaylist(playlist)
                            mainHandler.post {
                                Toast.makeText(this, "Playlist [$playlist] dihapus", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                builder.show()
            }
        }
    }

    private fun showSearchLibraryDialog() {
        val input = EditText(this).apply {
            hint = "Ketik judul video atau nama playlist..."
            setSingleLine(true)
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        AlertDialog.Builder(this)
            .setTitle("Cari di Koleksi")
            .setView(input)
            .setPositiveButton("Cari") { _, _ ->
                val q = input.text?.toString()?.trim().orEmpty()
                if (q.isEmpty()) {
                    Toast.makeText(this, "Masukkan kata kunci dulu", Toast.LENGTH_SHORT).show()
                } else {
                    runLibrarySearch(q)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun runLibrarySearch(query: String) {
        dbExecutor.execute {
            val dao = MeTubeDatabase.getInstance(this).dao()
            val bmHits = dao.searchBookmarks(query)
            val hHits = dao.searchHistory(query)
            val labels = mutableListOf<String>()
            val urls = mutableListOf<String>()

            for (b in bmHits) {
                labels.add("[${b.playlist}] ${b.title}")
                urls.add(b.url)
            }
            for (h in hHits) {
                labels.add("[Riwayat] ${h.title}")
                urls.add(h.url)
            }

            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (labels.isEmpty()) {
                    Toast.makeText(this, "Tidak ada hasil untuk \"$query\"", Toast.LENGTH_SHORT).show()
                    return@post
                }
                AlertDialog.Builder(this)
                    .setTitle("Hasil \"$query\" (${labels.size})")
                    .setItems(labels.toTypedArray()) { _, idx -> webView.loadUrl(urls[idx]) }
                    .setNegativeButton("Tutup", null)
                    .show()
            }
        }
    }

    private fun showMainMenu() {
        val view = layoutInflater.inflate(R.layout.sheet_control_center, null)
        val dialog = BottomSheetDialog(this)
        dialog.setContentView(view)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.setBackgroundColor(Color.TRANSPARENT)
        }

        val subtitle = view.findViewById<TextView>(R.id.sheetSubtitle)
        val cardAdBlock = view.findViewById<LinearLayout>(R.id.cardAdBlock)
        val txtAdBlock = view.findViewById<TextView>(R.id.txtAdBlockStatus)
        val cardBgAudio = view.findViewById<LinearLayout>(R.id.cardBgAudio)
        val txtBgAudio = view.findViewById<TextView>(R.id.txtBgAudioStatus)
        val cardAutoPip = view.findViewById<LinearLayout>(R.id.cardAutoPip)
        val txtAutoPip = view.findViewById<TextView>(R.id.txtAutoPipStatus)
        val cardFocus = view.findViewById<LinearLayout>(R.id.cardFocusMode)
        val txtFocus = view.findViewById<TextView>(R.id.txtFocusStatus)
        val cardSaver = view.findViewById<LinearLayout>(R.id.cardDataSaver)
        val txtSaver = view.findViewById<TextView>(R.id.txtSaverStatus)
        val cardLoop = view.findViewById<LinearLayout>(R.id.cardLoop)
        val txtLoop = view.findViewById<TextView>(R.id.txtLoopStatus)
        val btnSpeed = view.findViewById<TextView>(R.id.sheetBtnSpeed)
        val btnTimer = view.findViewById<TextView>(R.id.sheetBtnTimer)

        fun refreshCards() {
            subtitle.text = "MeTube By Ryuuan • ${blockedCount.get()} iklan diblokir"

            cardAdBlock.setBackgroundResource(if (adBlockEnabled) R.drawable.bg_card_toggle_on else R.drawable.bg_card_toggle_off)
            txtAdBlock.text = if (adBlockEnabled) "AKTIF • ${blockedCount.get()} blokir" else "Mati"
            txtAdBlock.setTextColor(Color.parseColor(if (adBlockEnabled) "#34D399" else "#94A3B8"))

            cardBgAudio.setBackgroundResource(if (backgroundAudioEnabled) R.drawable.bg_card_toggle_on else R.drawable.bg_card_toggle_off)
            txtBgAudio.text = if (backgroundAudioEnabled) "AKTIF" else "Mati"
            txtBgAudio.setTextColor(Color.parseColor(if (backgroundAudioEnabled) "#FF6B84" else "#94A3B8"))

            cardAutoPip.setBackgroundResource(if (autoPipOnHome) R.drawable.bg_card_toggle_on else R.drawable.bg_card_toggle_off)
            txtAutoPip.text = if (autoPipOnHome) "AKTIF" else "Mati"
            txtAutoPip.setTextColor(Color.parseColor(if (autoPipOnHome) "#FF6B84" else "#94A3B8"))

            cardFocus.setBackgroundResource(if (focusModeEnabled) R.drawable.bg_card_toggle_on else R.drawable.bg_card_toggle_off)
            txtFocus.text = if (focusModeEnabled) "Shorts Sembunyi" else "Normal"
            txtFocus.setTextColor(Color.parseColor(if (focusModeEnabled) "#FF6B84" else "#94A3B8"))

            cardSaver.setBackgroundResource(if (dataSaverMode) R.drawable.bg_card_toggle_on else R.drawable.bg_card_toggle_off)
            txtSaver.text = if (dataSaverMode) "240p/360p" else "Mati"
            txtSaver.setTextColor(Color.parseColor(if (dataSaverMode) "#38BDF8" else "#94A3B8"))

            cardLoop.setBackgroundResource(if (loopEnabled) R.drawable.bg_card_toggle_on else R.drawable.bg_card_toggle_off)
            txtLoop.text = if (loopEnabled) "AKTIF" else "Mati"
            txtLoop.setTextColor(Color.parseColor(if (loopEnabled) "#FF6B84" else "#94A3B8"))

            btnSpeed.text = "Speed ${playbackSpeed}x"
            btnTimer.text = if (sleepRemainingMinutes > 0) "Timer ${sleepRemainingMinutes}m" else "Sleep Timer"
        }

        refreshCards()

        view.findViewById<TextView>(R.id.sheetBtnClose).setOnClickListener { dialog.dismiss() }

        cardAdBlock.setOnClickListener {
            adBlockEnabled = !adBlockEnabled
            updateShieldBadge(force = true)
            refreshCards()
            webView.reload()
            Toast.makeText(this, "Ad-Blocker ${if (adBlockEnabled) "AKTIF" else "DIMATIKAN"}", Toast.LENGTH_SHORT).show()
        }
        cardBgAudio.setOnClickListener {
            backgroundAudioEnabled = !backgroundAudioEnabled
            webView.evaluateJavascript("window.__metubeBgEnabled = ${if (backgroundAudioEnabled) "true" else "false"};", null)
            if (!backgroundAudioEnabled) {
                cancelPendingBgResumes()
                BackgroundAudioService.stop(this)
                releaseWakeLock()
            }
            refreshCards()
            Toast.makeText(this, "Audio latar belakang: ${if (backgroundAudioEnabled) "AKTIF" else "Mati"}", Toast.LENGTH_SHORT).show()
        }
        cardAutoPip.setOnClickListener {
            autoPipOnHome = !autoPipOnHome
            updatePipParams()
            refreshCards()
            Toast.makeText(this, "Auto Pop-up saat Home: ${if (autoPipOnHome) "AKTIF" else "Mati"}", Toast.LENGTH_SHORT).show()
        }
        cardFocus.setOnClickListener {
            toggleFocusMode()
            refreshCards()
        }
        cardSaver.setOnClickListener {
            dataSaverMode = !dataSaverMode
            if (dataSaverMode) autoMaxQuality = false
            updateQualityBadge()
            injectEnhancements(webView)
            refreshCards()
            Toast.makeText(this, if (dataSaverMode) "Mode Hemat Kuota AKTIF" else "Mode Hemat Kuota dimatikan", Toast.LENGTH_SHORT).show()
        }
        cardLoop.setOnClickListener {
            loopEnabled = !loopEnabled
            injectEnhancements(webView)
            updateQuickBarState()
            refreshCards()
            Toast.makeText(this, "Auto-Loop ${if (loopEnabled) "AKTIF" else "dimatikan"}", Toast.LENGTH_SHORT).show()
        }

        view.findViewById<TextView>(R.id.sheetBtnPip).setOnClickListener {
            dialog.dismiss()
            mainHandler.postDelayed({ openFloatingOrPip() }, 160L)
        }
        btnSpeed.setOnClickListener {
            dialog.dismiss()
            showSpeedAndLoopDialog()
        }
        btnTimer.setOnClickListener {
            dialog.dismiss()
            showSleepTimerDialog()
        }
        view.findViewById<TextView>(R.id.sheetBtnQuality).setOnClickListener {
            dialog.dismiss()
            showQualityDialog()
        }
        view.findViewById<TextView>(R.id.sheetBtnSave).setOnClickListener {
            dialog.dismiss()
            promptSaveCurrentBookmark()
        }
        view.findViewById<TextView>(R.id.sheetBtnLibrary).setOnClickListener {
            dialog.dismiss()
            showLibraryDialog()
        }
        view.findViewById<TextView>(R.id.sheetBtnShare).setOnClickListener {
            dialog.dismiss()
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, webView.url ?: mobileUrl)
            }
            startActivity(Intent.createChooser(share, "Bagikan Tautan"))
        }
        view.findViewById<TextView>(R.id.sheetBtnCache).setOnClickListener {
            webView.clearCache(true)
            Toast.makeText(this, "Cache dibersihkan", Toast.LENGTH_SHORT).show()
        }
        view.findViewById<TextView>(R.id.sheetBtnLock).setOnClickListener {
            dialog.dismiss()
            setTouchLock(true)
        }
        val btnToggleBar = view.findViewById<TextView>(R.id.sheetBtnToggleBar)
        fun refreshToggleBar() {
            btnToggleBar.text = if (showQuickBar) "Bar Cepat Bawah Video: TAMPIL" else "Bar Cepat Bawah Video: Tersembunyi"
            btnToggleBar.setBackgroundResource(if (showQuickBar) R.drawable.bg_quick_btn_active else R.drawable.bg_quick_btn)
            btnToggleBar.setTextColor(Color.parseColor(if (showQuickBar) "#FF6B84" else "#CBD5E1"))
        }
        refreshToggleBar()
        btnToggleBar.setOnClickListener {
            showQuickBar = !showQuickBar
            getSharedPreferences("metube_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("show_quick_bar", showQuickBar)
                .apply()
            if (customView == null) {
                quickActionBar.visibility = if (showQuickBar) View.VISIBLE else View.GONE
            }
            refreshToggleBar()
        }

        view.findViewById<TextView>(R.id.sheetBtnUpdate).setOnClickListener {
            dialog.dismiss()
            AppUpdater.checkForUpdate(this, silentIfUpToDate = false)
        }
        view.findViewById<TextView>(R.id.sheetBtnAbout).setOnClickListener {
            dialog.dismiss()
            showAboutDialog()
        }

        dialog.show()
    }

    private fun showAboutDialog() {
        val curVer = AppUpdater.getCurrentVersionName(this)
        val msg = """
            Versi: $curVer (Min. Android 5.0 / API 21)
            Hak Cipta: © 2027 Ryuuan

            Fitur lengkap:
            • Control Center Bottom Sheet & Quick-Action Bar
            • Live Badge Ad-Blocker & Ikon Vector tajam
            • Mode Fokus (Hide Shorts) & Kunci Layar (Touch Lock)
            • Audio Latar Belakang stabil (Foreground Service + WifiLock)
            • Jendela Pop-up (PiP) fleksibel & Sleep Timer otomatis
            • Kontrol kecepatan 0.5x–3x, Lompat -10s/+10s/+30s & Auto-Loop
            • Riwayat & Bookmark lokal tanpa login
            • Hub anime resmi gratis & Mode Hemat Kuota
            • Layar penuh landscape otomatis
            • Cek Update otomatis & manual dengan keterangan changelog

            Iklan terblokir sesi ini: ${blockedCount.get()}
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("MeTube By Ryuuan")
            .setMessage(msg)
            .setPositiveButton("Oke", null)
            .setNeutralButton("Cek Update") { _, _ ->
                AppUpdater.checkForUpdate(this, silentIfUpToDate = false)
            }
            .show()
    }

    private fun exitVideoFullscreen() {
        val container = fullscreenContainer ?: return
        val decor = window.decorView as FrameLayout
        decor.removeView(container)
        fullscreenContainer = null
        fsGestureHideRunnable?.let { mainHandler.removeCallbacks(it) }
        fsGestureHideRunnable = null
        fsGestureHud = null
        fsGestureLabel = null
        fsGestureProgress = null
        val wlp = window.attributes
        wlp.screenBrightness = originalScreenBrightness
        window.attributes = wlp
        fsLockBtn = null
        fsLockOverlay = null
        touchLocked = false
        touchLockOverlay.visibility = View.GONE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        setChromeVisible(true)
        requestedOrientation = originalOrientation
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (touchLocked) {
            Toast.makeText(this, "Ketuk pill 'Layar Terkunci' untuk membuka", Toast.LENGTH_SHORT).show()
            return
        }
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
        if (level >= TRIM_MEMORY_COMPLETE || (!backgroundAudioEnabled && level >= TRIM_MEMORY_MODERATE)) {
            webView.clearCache(false)
        }
    }
}
