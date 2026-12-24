package app.cardbrowser

import android.net.Uri

/**
 * Adblocker bawaan: blokir request subresource ke domain iklan/tracker umum.
 * Berlaku juga di YouTube (iklan YT berat), TAPI domain konten video dan
 * thumbnail (googlevideo, ytimg, ggpht) tidak pernah diblokir supaya
 * pemutaran inti tetap jalan. Catatan: sebagian iklan YT disajikan dari
 * googlevideo yang sama dengan video utama, itu tidak bisa dibedakan
 * tanpa merusak video, jadi tidak disentuh.
 */
object AdBlocker {

    // Domain konten yang tidak boleh diblokir apa pun alasannya.
    private val protectedSuffixes = listOf(
        "googlevideo.com",
        "ytimg.com",
        "ggpht.com",
        "googleusercontent.com"
    )

    private val blockedSuffixes = listOf(
        // Google Ads / DoubleClick (termasuk iklan YouTube)
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "googleadsserving.cn",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "partner.googleadservices.com",
        "www.googleadservices.com",
        "ad.doubleclick.net",
        "stats.g.doubleclick.net",
        "cm.g.doubleclick.net",
        // Jaringan iklan umum
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "criteo.net",
        "amazon-adsystem.com",
        "adsrvr.org",
        "adnxs.com",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "smartadserver.com",
        "moatads.com",
        "ads.yahoo.com",
        "advertising.com",
        "adform.net",
        "bidswitch.net",
        "casalemedia.com",
        "contextweb.com",
        "gumgum.com",
        "indexww.com",
        "lijit.com",
        "mgid.com",
        "revcontent.com",
        "sharethrough.com",
        "teads.tv",
        "triplelift.com",
        "yieldmo.com",
        "zemanta.com",
        "2mdn.net",
        "adroll.com",
        "adsymptotic.com",
        "bluekai.com",
        "demdex.net",
        "everesttech.net",
        "exelator.com",
        "krxd.net",
        "mathtag.com",
        "mxptint.net",
        "rlcdn.com",
        "turn.com",
        // Tracker / analitik berat
        "google-analytics.com",
        "googletagmanager.com",
        "googletagservices.com",
        "scorecardresearch.com",
        "quantserve.com",
        "quantcount.com",
        "hotjar.com",
        "clarity.ms",
        "fullstory.com",
        "mixpanel.com",
        "segment.io",
        "amplitude.com",
        "branch.io",
        "appsflyer.com",
        "adjust.com",
        "kochava.com",
        "sentry.io",
        "bugsnag.com",
        "newrelic.com",
        "nr-data.net",
        "optimizely.com",
        "crazyegg.com",
        "mouseflow.com",
        "inspectlet.com",
        "luckyorange.com",
        "onesignal.com",
        "pushwoosh.com",
        "pubnub.com"
    )

    // Label subdomain yang hampir selalu iklan: ads.*, ad.*, adservice.*
    private val blockedLabels = setOf("ads", "ad", "adservice", "adserver", "banner", "banners")

    fun isYouTubeHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "youtu.be" || h.endsWith(".youtu.be") ||
            h == "youtube.com" || h.endsWith(".youtube.com") ||
            h == "youtube-nocookie.com" || h.endsWith(".youtube-nocookie.com")
    }

    fun shouldBlock(uri: Uri?, isMainFrame: Boolean): Boolean {
        if (uri == null || isMainFrame) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.path?.lowercase() ?: ""

        // Konten video/thumbnail tidak pernah diblokir.
        if (protectedSuffixes.any { host == it || host.endsWith(".$it") }) return false

        // Jalur iklan/pelacakan di domain besar yang tidak bisa diblokir utuh.
        if ((host == "facebook.com" || host.endsWith(".facebook.com")) &&
            (path.startsWith("/tr") || path.startsWith("/tr/"))
        ) return true
        if (isYouTubeHost(host) &&
            (path.contains("/pagead/") || path.contains("/api/stats/ads") ||
                path.contains("/ptracking") || path.contains("/api/stats/qoe"))
        ) return true
        if ((host == "google.com" || host.endsWith(".google.com")) &&
            (path.startsWith("/pagead/") || path.startsWith("/ads/") ||
                path.contains("/doubleclick/"))
        ) return true

        if (blockedSuffixes.any { host == it || host.endsWith(".$it") }) return true

        val labels = host.split(".")
        if (labels.size >= 3 && labels.first() in blockedLabels) return true
        if (labels.any { it == "doubleclick" || it == "googlesyndication" }) return true
        return false
    }

    /** CSS sembunyikan wadah iklan umum. Aman: hanya display:none. */
    val cosmeticJs: String = """
        (function(){
          if (window.__cbAdblock) return; window.__cbAdblock = true;
          var css = [
            'ins.adsbygoogle','.adsbygoogle','[id^="google_ads"]','[id^="div-gpt-ad"]',
            'iframe[src*="doubleclick"]','iframe[src*="googlesyndication"]',
            'iframe[src*="amazon-adsystem"]','iframe[id^="google_ads"]',
            '.ad-banner','.ad-container','.ads-container','.advertisement',
            '[class*="taboola"]','[id*="taboola"]','[class*="outbrain"]',
            'ytd-ad-slot-renderer','ytd-in-feed-ad-layout-renderer',
            'ytd-promoted-sparkles-web-renderer','ytd-promoted-video-renderer',
            'ytd-display-ad-renderer','#masthead-ad','ytd-banner-promo-renderer',
            '.ytp-ad-overlay-container'
          ].join(',') + '{display:none !important;}';
          var s = document.createElement('style');
          s.textContent = css;
          (document.head || document.documentElement).appendChild(s);
        })();
    """.trimIndent()

    /**
     * Jaga YouTube tetap mengira halaman terlihat, supaya tidak auto-pause
     * saat pindah tab / aplikasi di-background. Event visibilitychange
     * ditahan di fase capture dari window sebelum sampai ke player.
     */
    val youtubeKeepAliveJs: String = """
        (function(){
          if (window.__cbYtKeepAlive) return; window.__cbYtKeepAlive = true;
          try {
            Object.defineProperty(document, 'hidden', {get: function(){ return false; }});
            Object.defineProperty(document, 'visibilityState', {get: function(){ return 'visible'; }});
          } catch (e) {}
          window.addEventListener('visibilitychange', function(e){
            e.stopPropagation(); e.stopImmediatePropagation();
          }, true);
          document.addEventListener('visibilitychange', function(e){
            e.stopPropagation(); e.stopImmediatePropagation();
          }, true);
        })();
    """.trimIndent()
}
