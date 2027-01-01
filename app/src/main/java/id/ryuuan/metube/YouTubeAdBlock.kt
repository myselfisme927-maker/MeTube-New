package id.ryuuan.metube

import android.net.Uri
import android.webkit.WebResourceResponse
import android.webkit.WebView
import java.io.ByteArrayInputStream

object YouTubeAdBlock {

    private val emptyBytes = ByteArray(0)

    private val blockedHosts = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "adservice.google.co.id",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "static.doubleclick.net",
        "googleads.g.doubleclick.net",
        "pubads.g.doubleclick.net",
        "securepubads.g.doubleclick.net",
        "imasdk.googleapis.com",
        "ade.googlesyndication.com",
        "partnerad.l.google.com"
    )

    private val blockedYoutubePaths = arrayOf(
        "/pagead/",
        "/api/stats/ads"
    )

    fun isBlocked(uri: Uri?): Boolean {
        val host = uri?.host?.lowercase() ?: return false
        // Jangan pernah blokir domain stream video (googlevideo.com) agar tidak macet / putus
        if (host.contains("googlevideo.com")) return false
        if (host.contains("doubleclick") || host.contains("googlesyndication") || host.contains("googleadservices")) {
            return true
        }
        if (host in blockedHosts) return true
        for (domain in blockedHosts) {
            if (host.endsWith(".$domain")) return true
        }
        if (host.contains("youtube.com")) {
            val path = uri.encodedPath.orEmpty().lowercase()
            for (kw in blockedYoutubePaths) {
                if (path.contains(kw)) return true
            }
        }
        return false
    }

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(emptyBytes))

    fun injectAdBlockerAndQuality(view: WebView?, autoMaxQuality: Boolean) {
        if (view == null) return
        val qualityFlag = if (autoMaxQuality) "true" else "false"
        val js = """
            (function() {
                // Perbarui flag kualitas tanpa membuat interval baru
                window.__metubeAutoMax = $qualityFlag;
                if (window.__metubeSmoothAdBlock) return;
                window.__metubeSmoothAdBlock = true;

                // 1. CSS anti-iklan ringan (sekali saja)
                const cssId = 'metube-adblock-css';
                if (!document.getElementById(cssId)) {
                    const style = document.createElement('style');
                    style.id = cssId;
                    style.textContent = `
                        ytm-promoted-sparkles-web-renderer,
                        ytm-promoted-video-renderer,
                        ytm-ad-slot-renderer,
                        ytm-companion-ad-renderer,
                        ytm-in-feed-ad-layout-renderer,
                        ytm-statement-banner-renderer,
                        ytm-banner-promo-renderer,
                        ytm-brand-video-shelf-renderer,
                        ytd-ad-slot-renderer,
                        ytd-in-feed-ad-layout-renderer,
                        ytd-promoted-sparkles-web-renderer,
                        ytd-banner-promo-renderer,
                        ytd-player-legacy-desktop-watch-ads-renderer,
                        ytd-display-ad-renderer,
                        #masthead-ad,
                        #player-ads,
                        .ytp-ad-overlay-container,
                        .ytp-ad-overlay-slot,
                        .ytp-ad-image-overlay,
                        .ytp-ad-text-overlay,
                        .ytp-ad-player-overlay,
                        .ytp-ad-action-interstitial,
                        .ytd-merch-shelf-renderer,
                        .mealbar-promo-renderer,
                        ytm-mealbar-promo-renderer {
                            display: none !important;
                            height: 0 !important;
                            min-height: 0 !important;
                            visibility: hidden !important;
                            pointer-events: none !important;
                        }
                    `;
                    (document.head || document.documentElement).appendChild(style);
                }

                // 2. Skip iklan sangat ringan — ZERO gangguan pada decoder video & audio utama
                const skipBtnSel = '.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-ad-overlay-close-button, button[aria-label*="Skip"], button[aria-label*="Lewati"]';
                let adBoostActive = false;
                let wasMutedBeforeAd = false;

                const checkAndSkipAd = () => {
                    const player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                    if (!player) return;
                    const isAd = player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting');
                    if (!isAd) {
                        if (adBoostActive) {
                            adBoostActive = false;
                            const v = player.querySelector('video');
                            if (v) {
                                const targetSpeed = window.__metubeSpeed || 1;
                                if (Math.abs(v.playbackRate - targetSpeed) > 0.01) {
                                    v.playbackRate = targetSpeed;
                                }
                                v.muted = wasMutedBeforeAd;
                            }
                        }
                        return;
                    }

                    const skipBtn = document.querySelector(skipBtnSel);
                    if (skipBtn) skipBtn.click();

                    const v = player.querySelector('video');
                    if (v) {
                        if (!adBoostActive) {
                            wasMutedBeforeAd = v.muted;
                            adBoostActive = true;
                        }
                        if (!v.muted) v.muted = true;
                        if (v.playbackRate !== 4) v.playbackRate = 4;
                    }
                };

                // 3. Set kualitas tertinggi HANYA SEKALI per video baru (bukan setiap 3 detik!)
                let lastQualityUrl = '';
                const applyQualityOncePerVideo = () => {
                    if (!window.__metubeAutoMax || window.__metubeDataSaver) return;
                    const url = location.href;
                    if (!url.includes('/watch') || url === lastQualityUrl) return;
                    try {
                        const mp = document.getElementById('movie_player');
                        if (mp && typeof mp.getAvailableQualityLevels === 'function' && typeof mp.setPlaybackQuality === 'function') {
                            const levels = mp.getAvailableQualityLevels();
                            if (levels && levels.length > 0) {
                                lastQualityUrl = url;
                                // Pilih 1080p jika ada, bukan memaksa 4K/8K yang bikin macet & audio telat
                                const preferred = levels.includes('hd1080') ? 'hd1080'
                                    : levels.includes('hd720') ? 'hd720'
                                    : levels[0];
                                mp.setPlaybackQuality(preferred);
                            }
                        }
                    } catch (e) {}
                };

                const dismissPromos = () => {
                    const btns = document.querySelectorAll('ytm-mealbar-promo-renderer button, tp-yt-paper-dialog #dismiss-button button');
                    for (const b of btns) {
                        const t = (b.innerText || '').toLowerCase();
                        if (t.includes('no thanks') || t.includes('tidak') || t.includes('dismiss') || t.includes('tutup')) {
                            b.click();
                        }
                    }
                };

                setInterval(checkAndSkipAd, 350);
                setInterval(applyQualityOncePerVideo, 2000);
                setInterval(dismissPromos, 3500);

                if (document.title && document.title.includes('YouTube')) {
                    document.title = document.title.replace(/YouTube/g, 'MeTube');
                }
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }
}
