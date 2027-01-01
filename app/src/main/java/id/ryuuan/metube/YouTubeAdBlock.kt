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

        // JANGAN pernah blokir domain stream video (googlevideo.com) agar video tidak macet di tengah!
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
                if (window.__metubeStableAdBlock) return;
                window.__metubeStableAdBlock = true;

                // 1. CSS anti-iklan ringan (tanpa menyentuh elemen player utama)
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

                // 2. Skip iklan aman — tidak pernah memotong atau menghentikan video utama
                const skipBtnSel = '.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-ad-overlay-close-button, .ytp-ad-skip-button-slot button, button[aria-label*="Skip"], button[aria-label*="Lewati"]';
                let adBoostActive = false;
                let wasMutedBeforeAd = false;

                const checkAndSkipAd = () => {
                    const player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                    if (!player) return;
                    const isAd = player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting');
                    const video = player.querySelector('video') || document.querySelector('video');

                    if (isAd) {
                        if (!adBoostActive && video) {
                            wasMutedBeforeAd = video.muted;
                            adBoostActive = true;
                        }
                        const skipBtn = document.querySelector(skipBtnSel);
                        if (skipBtn) {
                            skipBtn.click();
                        }
                        if (video) {
                            video.muted = true;
                            // Gunakan percepatan aman (8x) — JANGAN lompat paksa ke duration
                            // agar tidak memicu video utama berhenti sendiri
                            if (video.playbackRate < 8) {
                                video.playbackRate = 8;
                            }
                        }
                    } else if (adBoostActive) {
                        adBoostActive = false;
                        if (video) {
                            const targetSpeed = window.__metubeSpeed || 1;
                            video.playbackRate = targetSpeed;
                            video.muted = wasMutedBeforeAd;
                        }
                    }
                };

                // Tutup popup promo sesekali (tiap 2.5 detik)
                const dismissPromos = () => {
                    const btns = document.querySelectorAll('ytm-mealbar-promo-renderer button, tp-yt-paper-dialog #dismiss-button button');
                    for (const b of btns) {
                        const t = (b.innerText || '').toLowerCase();
                        if (t.includes('no thanks') || t.includes('tidak') || t.includes('dismiss') || t.includes('tutup')) {
                            b.click();
                        }
                    }
                };

                // 3. Auto kualitas tertinggi
                const preferMaxQuality = () => {
                    if (!$qualityFlag) return;
                    try {
                        const mp = document.getElementById('movie_player');
                        if (mp && typeof mp.getAvailableQualityLevels === 'function' && typeof mp.setPlaybackQualityRange === 'function') {
                            const levels = mp.getAvailableQualityLevels();
                            if (levels && levels.length > 0) {
                                const best = levels[0];
                                mp.setPlaybackQualityRange(best, best);
                                if (typeof mp.setPlaybackQuality === 'function') {
                                    mp.setPlaybackQuality(best);
                                }
                            }
                        }
                    } catch (e) {}
                };

                setInterval(checkAndSkipAd, 150);
                setInterval(dismissPromos, 2500);
                setInterval(preferMaxQuality, 3500);

                document.addEventListener('loadedmetadata', checkAndSkipAd, true);
                document.addEventListener('playing', checkAndSkipAd, true);

                if (document.title && document.title.includes('YouTube')) {
                    document.title = document.title.replace(/YouTube/g, 'MeTube');
                }

                checkAndSkipAd();
                setTimeout(preferMaxQuality, 1000);
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }
}
