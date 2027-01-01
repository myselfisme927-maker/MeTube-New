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

    private val blockedPathKeywords = arrayOf(
        "/pagead/",
        "/api/stats/ads",
        "/ptracking",
        "/get_midroll_info",
        "/pcs/activeview",
        "/youtubei/v1/log_event",
        "adformat=",
        "&ctier=l",
        "&oad="
    )

    fun isBlocked(uri: Uri?): Boolean {
        val host = uri?.host?.lowercase() ?: return false

        // Short-circuit super cepat untuk domain iklan paling umum
        if (host.contains("doubleclick") || host.contains("googlesyndication") || host.contains("googleadservices")) {
            return true
        }
        if (host in blockedHosts) return true
        for (domain in blockedHosts) {
            if (host.endsWith(".$domain")) return true
        }

        if (host.contains("youtube.com") || host.contains("googlevideo.com")) {
            val pathAndQuery = (uri.encodedPath.orEmpty() + "?" + uri.encodedQuery.orEmpty()).lowercase()
            for (kw in blockedPathKeywords) {
                if (pathAndQuery.contains(kw)) return true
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
                if (window.__metubeFastAdBlock) return;
                window.__metubeFastAdBlock = true;

                // 1. Injeksi CSS anti-iklan instan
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
                        .ad-container,
                        .ad-div,
                        .video-ads,
                        .ytp-ad-module,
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

                // 2. Skip iklan instan & hemat CPU (tidak spam query DOM saat video normal)
                const skipBtnSel = '.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-ad-overlay-close-button, .ytp-ad-skip-button-slot button, button[aria-label*="Skip"], button[aria-label*="Lewati"]';
                let adBoostActive = false;

                const checkAndSkipAd = () => {
                    const player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                    const isAd = player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'));

                    if (isAd) {
                        adBoostActive = true;
                        const skipBtn = document.querySelector(skipBtnSel);
                        if (skipBtn) skipBtn.click();

                        const video = player.querySelector('video') || document.querySelector('video');
                        if (video) {
                            video.muted = true;
                            if (isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.2) {
                                video.currentTime = video.duration;
                            } else {
                                video.playbackRate = 16;
                            }
                        }
                    } else if (adBoostActive) {
                        adBoostActive = false;
                        const video = document.querySelector('video');
                        if (video) {
                            video.playbackRate = 1;
                            video.muted = false;
                        }
                    }
                };

                // Tutup popup Premium/login sesekali saja (tiap 2 detik agar ringan)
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

                // Pakai loop cepat 100ms tapi cuma kerja keras kalau iklan lagi muncul
                setInterval(checkAndSkipAd, 100);
                setInterval(dismissPromos, 2000);
                setInterval(preferMaxQuality, 3000);

                // Dengarkan perubahan metadata video supaya iklan terdeteksi detik 0
                document.addEventListener('loadedmetadata', checkAndSkipAd, true);
                document.addEventListener('playing', checkAndSkipAd, true);

                // Rebranding judul tab
                if (document.title && document.title.includes('YouTube')) {
                    document.title = document.title.replace(/YouTube/g, 'MeTube');
                }

                checkAndSkipAd();
                setTimeout(preferMaxQuality, 800);
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }
}
