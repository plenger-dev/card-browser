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
        "googleusercontent.com",
        // Stream lagu + sampul Spotify tidak pernah diblokir.
        "scdn.co",
        "spotifycdn.com"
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

    fun isStealthyHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "stealthy.co" || h.endsWith(".stealthy.co")
    }

    fun isShifterHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "shifter.io" || h.endsWith(".shifter.io")
    }

    fun isSpotifyHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "spotify.com" || h.endsWith(".spotify.com")
    }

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

        // Jalur Muse/Meta (upload media, kirim pesan, websocket API)
        // tidak pernah diblokir: memotongnya membuat upload muter di
        // "menyiapkan upload media" lalu pengiriman tidak dikonfirmasi.
        if (host == "muse.ai" || host.endsWith(".muse.ai") ||
            host == "meta.ai" || host.endsWith(".meta.ai") ||
            host == "meta.com" || host.endsWith(".meta.com") ||
            host.endsWith(".fbcdn.net") || host.endsWith(".fbsbx.com") ||
            host == "graph.facebook.com"
        ) return false

        // Web proxy Stealthy: sesi browsing-nya hidup di subdomain
        // stealthy.co (iframe sesi, websocket, aset). Memotong satu
        // saja membuat halaman nyangkut "Preparing your browsing
        // session..." selamanya. Seluruh jalur Stealthy dilindungi,
        // adblocker situs lain tetap jalan.
        if (isStealthyHost(host)) return false

        // Web proxy Shifter: sesi browsing hidup di shifter.io/
        // subdomainnya (iframe, websocket, gateway) dan dimulai
        // sesudah reCAPTCHA Google. Memotong satu jalur saja
        // membuat tab sesi nyangkut "Preparing your browsing
        // session..." selamanya. Seluruh Shifter + reCAPTCHA
        // dilindungi; adblocker situs lain tetap jalan.
        if (isShifterHost(host)) return false
        if (host == "recaptcha.net" || host.endsWith(".recaptcha.net") ||
            host == "www.gstatic.com" && path.startsWith("/recaptcha") ||
            (host == "google.com" || host.endsWith(".google.com")) &&
            path.startsWith("/recaptcha")
        ) return false

        // Jalur iklan/pelacakan di domain besar yang tidak bisa diblokir utuh.
        if ((host == "facebook.com" || host.endsWith(".facebook.com")) &&
            (path.startsWith("/tr") || path.startsWith("/tr/"))
        ) return true
        if (isYouTubeHost(host) &&
            (path.contains("/pagead/") || path.contains("/api/stats/ads") ||
                path.contains("/api/stats/atr") || path.contains("/ptracking") ||
                path.contains("/api/stats/qoe") || path.contains("/get_midroll_") ||
                path.contains("/ad_break") || path.contains("doubleclick"))
        ) return true
        // Lisensi DRM/EME + playback Spotify tidak pernah diblokir,
        // kalau tidak web player menampilkan "Playback dinonaktifkan".
        if (isSpotifyHost(host) && (
                path.contains("license") || path.contains("widevine") ||
                    path.contains("/drm") || path.contains("playback") ||
                    path.contains("keymaster") || path.contains("/token")
                )
        ) return false
        // Spotify web player: jalur iklan/tracking dikenal diblokir,
        // stream lagu (scdn/spotifycdn di atas) dilindungi. Iklan audio
        // akun gratis bisa datang dari stream yang sama dengan lagu,
        // jadi ini memangkas iklan, bukan jaminan bebas iklan 100%.
        if (isSpotifyHost(host) && (
                host.startsWith("ads-") || host.startsWith("ads.") ||
                    host.startsWith("adeventtracker.") ||
                    host.startsWith("heads-ads.") ||
                    host.startsWith("adx.") ||
                    path.contains("/ads/") || path.contains("/ad-logic") ||
                    path.contains("/gabo-receiver") ||
                    path.contains("/ad-event") ||
                    path.contains("/ads-tracking")
                )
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
            '.ytp-ad-overlay-container','.ytp-ad-overlay-slot',
            // Tampilan mobile (m.youtube.com) memakai elemen ytm-*.
            'ytm-ad-slot-renderer','ytm-in-feed-ad-layout-renderer',
            'ytm-promoted-video-renderer','ytm-promoted-sparkles-web-renderer',
            'ytm-companion-ad-renderer','ytm-display-ad-renderer',
            'ytm-banner-promo-renderer','ad-slot-renderer',
            '.ad-container','.ytm-ad-overlay','.player-ad-overlay',
            'ytm-mealbar-promo-renderer','ytd-mealbar-promo-renderer'
          ].join(',') + '{display:none !important;}';
          var s = document.createElement('style');
          s.textContent = css;
          (document.head || document.documentElement).appendChild(s);
        })();
    """.trimIndent()

    /**
     * Adblock khusus YouTube, disuntik sedini mungkin (document-start).
     * Iklan in-stream YT tidak datang dari domain iklan, tapi dari field
     * adPlacements/playerAds/adSlots di respons player (ytInitialPlayerResponse
     * dan youtubei/v1/player|next), lalu videonya disajikan dari googlevideo
     * yang sama dengan video utama. Jadi field iklan itu dibuang sebelum
     * dipakai player. Iklan yang tetap lolos di-skip/dipercepat otomatis.
     * Batasan jujur: respons protobuf dan iklan server-side yang sudah
     * menyatu di stream video tidak bisa dibuang cara ini.
     */
    val youtubeAdblockJs: String = """
        (function(){
          if (window.__cbYtAdblock) return; window.__cbYtAdblock = true;
          var AD_KEYS = {adPlacements:1, playerAds:1, adSlots:1,
            adBreakHeartbeatParams:1};
          var AD_RENDERERS = {adSlotRenderer:1, inFeedAdLayoutRenderer:1,
            promotedSparklesWebRenderer:1, promotedVideoRenderer:1,
            displayAdRenderer:1, companionAdRenderer:1, searchPyvRenderer:1};
          function isAdItem(x){
            if (!x || typeof x !== 'object') return false;
            for (var k in x) { if (AD_RENDERERS[k]) return true; }
            return false;
          }
          function prune(x, depth){
            if (!x || typeof x !== 'object' || depth > 16) return x;
            var i, k;
            if (Array.isArray(x)) {
              for (i = x.length - 1; i >= 0; i--) {
                if (isAdItem(x[i])) x.splice(i, 1);
                else prune(x[i], depth + 1);
              }
              return x;
            }
            for (k in x) {
              if (AD_KEYS[k]) delete x[k];
              else prune(x[k], depth + 1);
            }
            return x;
          }
          function hasAdKeys(t){
            return typeof t === 'string' &&
              (t.indexOf('adPlacements') >= 0 || t.indexOf('playerAds') >= 0 ||
               t.indexOf('adSlots') >= 0);
          }
          var origParse = JSON.parse;
          function pruneText(t){
            if (!hasAdKeys(t)) return t;
            try { return JSON.stringify(prune(origParse(t), 0)); }
            catch (e) { return t; }
          }
          // 1) Objek awal halaman: pangkas begitu YouTube memasangnya.
          ['ytInitialPlayerResponse', 'ytInitialData'].forEach(function(name){
            var val;
            try {
              Object.defineProperty(window, name, {
                configurable: true, enumerable: true,
                get: function(){ return val; },
                set: function(v){ val = prune(v, 0); }
              });
            } catch (e) {}
          });
          try {
            var ytplayerVal;
            Object.defineProperty(window, 'ytplayer', {
              configurable: true, enumerable: true,
              get: function(){ return ytplayerVal; },
              set: function(v){
                try {
                  var args = v && v.config && v.config.args;
                  if (args) {
                    if (args.player_response)
                      args.player_response = pruneText(args.player_response);
                    if (args.raw_player_response)
                      args.raw_player_response = pruneText(args.raw_player_response);
                  }
                } catch (e) {}
                ytplayerVal = v;
              }
            });
          } catch (e) {}
          // 2) JSON.parse apa pun yang memuat field iklan player.
          JSON.parse = function(text, reviver){
            var out = origParse(text, reviver);
            if (hasAdKeys(text)) prune(out, 0);
            return out;
          };
          // 3) Respons fetch (youtubei player/next/dll) lewat .json()/.text().
          if (window.Response && Response.prototype) {
            var origJson = Response.prototype.json;
            var origText = Response.prototype.text;
            Response.prototype.json = function(){
              return origJson.call(this).then(function(data){
                return prune(data, 0);
              });
            };
            Response.prototype.text = function(){
              return origText.call(this).then(function(t){
                return pruneText(t);
              });
            };
          }
          // 4) Respons XHR youtubei: responseText/response dipangkas.
          try {
            var xhrOpen = XMLHttpRequest.prototype.open;
            var xhrSend = XMLHttpRequest.prototype.send;
            var textDesc = Object.getOwnPropertyDescriptor(
              XMLHttpRequest.prototype, 'responseText');
            var respDesc = Object.getOwnPropertyDescriptor(
              XMLHttpRequest.prototype, 'response');
            XMLHttpRequest.prototype.open = function(method, url){
              this.__cbUrl = url;
              return xhrOpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function(){
              var url = String(this.__cbUrl || '');
              if (/youtubei\/v1\/(player|next|browse|search|get_watch)/.test(url) &&
                  textDesc && respDesc) {
                var self = this, cacheText = null, cacheResp = null, done = false;
                try {
                  Object.defineProperty(self, 'responseText', {
                    configurable: true,
                    get: function(){
                      var raw = textDesc.get.call(self);
                      if (self.readyState < 4) return raw;
                      if (cacheText === null) cacheText = pruneText(raw);
                      return cacheText;
                    }
                  });
                  Object.defineProperty(self, 'response', {
                    configurable: true,
                    get: function(){
                      var raw = respDesc.get.call(self);
                      if (self.readyState < 4) return raw;
                      if (!done) {
                        done = true;
                        if (self.responseType === 'json') cacheResp = prune(raw, 0);
                        else if (!self.responseType || self.responseType === 'text')
                          cacheResp = pruneText(raw);
                        else cacheResp = raw;
                      }
                      return cacheResp;
                    }
                  });
                } catch (e) {}
              }
              return xhrSend.apply(this, arguments);
            };
          } catch (e) {}
          // 5) Iklan yang tetap lolos: klik skip, atau percepat+seek
          // sampai selesai. Interval ringan 500ms, hanya querySelector.
          var rateTouched = false, prevMuted = null;
          function tick(){
            try {
              var video = document.querySelector('video');
              var adShowing = document.querySelector('.ad-showing');
              if (!adShowing) {
                if (rateTouched && video) {
                  video.playbackRate = 1;
                  if (prevMuted !== null) video.muted = prevMuted;
                }
                rateTouched = false; prevMuted = null;
                return;
              }
              var skip = document.querySelector(
                '.ytp-skip-ad-button,.ytp-ad-skip-button,' +
                '.ytp-ad-skip-button-modern,.ytm-skip-ad-button,' +
                'button[class*="skip-ad"],button[class*="skipAd"]');
              if (skip) { skip.click(); return; }
              var close = document.querySelector(
                '.ytp-ad-overlay-close-button,.ytm-ad-overlay-close-button');
              if (close) close.click();
              if (video && isFinite(video.duration) && video.duration > 0) {
                if (prevMuted === null) prevMuted = video.muted;
                video.muted = true;
                if (video.playbackRate < 8) video.playbackRate = 8;
                rateTouched = true;
                if (video.duration - video.currentTime > 1) {
                  try {
                    video.currentTime = Math.max(
                      video.currentTime, video.duration - 0.5);
                  } catch (e) {}
                }
              }
            } catch (e) {}
          }
          setInterval(tick, 500);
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
