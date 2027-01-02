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
        "/api/stats/ads",
        "/pcs/activeview",
        "/youtubei/v1/player/ad_break"
    )

    // Layer 1: Network Request Blocker (ZERO gangguan ke stream googlevideo.com)
    fun isBlocked(uri: Uri?): Boolean {
        val host = uri?.host?.lowercase() ?: return false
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

    // Layer 2 (Ala Brave Shields): JSON-Prune Scriptlet
    // Membuang data iklan (adPlacements, playerAds, adSlots) sebelum diproses player!
    fun injectEarlyShield(view: WebView?) {
        if (view == null) return
        val script = """
            (function() {
                if (window.__metubeBraveShield) return;
                window.__metubeBraveShield = true;

                const AD_KEYS = ['adPlacements', 'playerAds', 'adSlots', 'adBreakHeartbeatParams', 'adBreakParams'];

                function pruneAds(obj) {
                    if (!obj || typeof obj !== 'object') return obj;
                    try {
                        for (let i = 0; i < AD_KEYS.length; i++) {
                            const k = AD_KEYS[i];
                            if (k in obj) delete obj[k];
                        }
                        if (obj.playerResponse && typeof obj.playerResponse === 'object') {
                            pruneAds(obj.playerResponse);
                        }
                        if (obj.responseContext && obj.responseContext.adSignalsInfo) {
                            delete obj.responseContext.adSignalsInfo;
                        }
                    } catch (e) {}
                    return obj;
                }

                // 2a. Intercept ytInitialPlayerResponse sedini mungkin
                try {
                    let _ytpr = window.ytInitialPlayerResponse;
                    if (_ytpr) pruneAds(_ytpr);
                    Object.defineProperty(window, 'ytInitialPlayerResponse', {
                        configurable: true,
                        enumerable: true,
                        get() { return _ytpr; },
                        set(v) { _ytpr = pruneAds(v); }
                    });
                } catch (e) {}

                // 2b. Wrap JSON.parse (cepat: hanya jalan kalau teks mengandung kata kunci iklan)
                try {
                    const _origParse = JSON.parse;
                    JSON.parse = function(text, reviver) {
                        const res = _origParse.call(this, text, reviver);
                        if (typeof text === 'string' && (
                            text.indexOf('adPlacements') !== -1 ||
                            text.indexOf('playerAds') !== -1 ||
                            text.indexOf('adSlots') !== -1
                        )) {
                            return pruneAds(res);
                        }
                        return res;
                    };
                } catch (e) {}

                // 2c. Wrap window.fetch khusus API player (/youtubei/v1/player)
                try {
                    if (typeof window.fetch === 'function') {
                        const _origFetch = window.fetch;
                        window.fetch = async function(input, init) {
                            const url = typeof input === 'string' ? input : (input && input.url ? input.url : '');
                            if (url.indexOf('/youtubei/v1/player/ad_break') !== -1) {
                                return new Response('{}', { status: 200, headers: { 'Content-Type': 'application/json' } });
                            }
                            const resp = await _origFetch.apply(this, arguments);
                            if (url.indexOf('/youtubei/v1/player') !== -1 && resp && resp.ok) {
                                try {
                                    const clone = resp.clone();
                                    const data = await clone.json();
                                    pruneAds(data);
                                    return new Response(JSON.stringify(data), {
                                        status: resp.status,
                                        statusText: resp.statusText,
                                        headers: resp.headers
                                    });
                                } catch (e) {
                                    return resp;
                                }
                            }
                            return resp;
                        };
                    }
                } catch (e) {}
            })();
        """.trimIndent()
        view.evaluateJavascript(script, null)
    }

    // Layer 3 & 4: Cosmetic CSS + Kualitas 1x per video + Fallback Auto-Skip
    fun injectAdBlockerAndQuality(view: WebView?, autoMaxQuality: Boolean) {
        if (view == null) return
        injectEarlyShield(view)

        val qualityFlag = if (autoMaxQuality) "true" else "false"
        val js = """
            (function() {
                window.__metubeAutoMax = $qualityFlag;
                if (window.__metubeSmoothAdBlock) return;
                window.__metubeSmoothAdBlock = true;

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
                        ytm-companion-slot-renderer,
                        ytd-ad-slot-renderer,
                        ytd-in-feed-ad-layout-renderer,
                        ytd-promoted-sparkles-web-renderer,
                        ytd-banner-promo-renderer,
                        ytd-player-legacy-desktop-watch-ads-renderer,
                        ytd-display-ad-renderer,
                        ytd-action-companion-ad-renderer,
                        ytd-companion-slot-renderer,
                        ytd-enforcement-message-view-model,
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

                setInterval(checkAndSkipAd, 300);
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
