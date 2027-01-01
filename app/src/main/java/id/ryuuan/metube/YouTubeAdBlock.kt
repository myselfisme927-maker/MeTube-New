package id.ryuuan.metube

import android.net.Uri
import android.webkit.WebResourceResponse
import android.webkit.WebView
import java.io.ByteArrayInputStream

object YouTubeAdBlock {

    private val blockedHosts = listOf(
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

    private val blockedPathKeywords = listOf(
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
        if (uri == null) return false
        val host = uri.host?.lowercase() ?: return false
        val full = uri.toString().lowercase()

        if (blockedHosts.any { host == it || host.endsWith(".$it") }) {
            return true
        }
        if ((host.contains("youtube.com") || host.contains("googlevideo.com")) &&
            blockedPathKeywords.any { full.contains(it) }
        ) {
            return true
        }
        return false
    }

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    fun injectAdBlockerAndQuality(view: WebView?, autoMaxQuality: Boolean) {
        if (view == null) return
        val qualityFlag = if (autoMaxQuality) "true" else "false"
        val js = """
            (function() {
                if (window.__metubeRyuuanInjected) return;
                window.__metubeRyuuanInjected = true;

                // 1. Sembunyikan semua elemen iklan & promosi YouTube Premium
                const style = document.createElement('style');
                style.id = 'metube-adblock-css';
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
                    ytm-mealbar-promo-renderer,
                    tp-yt-paper-dialog:has(yt-mealbar-promo-renderer),
                    ytm-pivot-bar-item-renderer:has([href="/premium"]) {
                        display: none !important;
                        height: 0 !important;
                        min-height: 0 !important;
                        visibility: hidden !important;
                        pointer-events: none !important;
                    }
                `;
                (document.head || document.documentElement).appendChild(style);

                // 2. Auto-skip & percepat iklan video yang sempat muncul
                const killVideoAds = () => {
                    try {
                        const skipSelectors = [
                            '.ytp-skip-ad-button',
                            '.ytp-ad-skip-button',
                            '.ytp-ad-skip-button-modern',
                            '.ytp-ad-overlay-close-button',
                            '.ytp-ad-skip-button-slot button',
                            'button[aria-label*="Skip"]',
                            'button[aria-label*="Lewati"]'
                        ];
                        for (const sel of skipSelectors) {
                            const btn = document.querySelector(sel);
                            if (btn) btn.click();
                        }

                        // Tutup popup tawaran Premium / Login nag
                        const dismissBtns = document.querySelectorAll(
                            'ytm-mealbar-promo-renderer button, tp-yt-paper-dialog #dismiss-button button, .dismiss-button'
                        );
                        dismissBtns.forEach(b => {
                            const txt = (b.innerText || '').toLowerCase();
                            if (txt.includes('no thanks') || txt.includes('tidak') || txt.includes('dismiss') || txt.includes('tutup')) {
                                b.click();
                            }
                        });

                        const player = document.querySelector('.html5-video-player');
                        const isAd = player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'));
                        const video = document.querySelector('video');
                        if (isAd && video) {
                            video.muted = true;
                            if (isFinite(video.duration) && video.duration > 0) {
                                video.currentTime = video.duration;
                            } else {
                                video.playbackRate = 16;
                            }
                        } else if (video && video.playbackRate === 16) {
                            video.playbackRate = 1;
                        }
                    } catch (e) {}
                };

                // 3. Minta kualitas tertinggi yang tersedia jika aktif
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

                // 4. Rebranding halus title tab
                if (document.title && document.title.includes('YouTube')) {
                    document.title = document.title.replace(/YouTube/g, 'MeTube');
                }

                setInterval(killVideoAds, 350);
                setInterval(preferMaxQuality, 2500);
                new MutationObserver(killVideoAds).observe(document.documentElement, {
                    childList: true,
                    subtree: true
                });
                killVideoAds();
                setTimeout(preferMaxQuality, 1200);
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }
}
