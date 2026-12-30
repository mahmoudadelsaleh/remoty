package com.mahmoudadel.masbrowser.mobile

import java.net.URI

/**
 * The built-in ad control. Two layers: a host blocker that answers requests before they leave
 * the phone, and a cosmetic pass that hides what is already in the page.
 */
object AdBlock {

    /** Ad, tracker and pop-under hosts. Kept to well-known offenders so pages keep working. */
    private val hosts = setOf(
        "doubleclick.net",
        "googleadservices.com",
        "googlesyndication.com",
        "google-analytics.com",
        "googletagmanager.com",
        "googletagservices.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "partner.googleadservices.com",
        "amazon-adsystem.com",
        "ads.yahoo.com",
        "adnxs.com",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "criteo.com",
        "criteo.net",
        "taboola.com",
        "outbrain.com",
        "scorecardresearch.com",
        "quantserve.com",
        "moatads.com",
        "adcolony.com",
        "applovin.com",
        "unityads.unity3d.com",
        "inmobi.com",
        "mopub.com",
        "chartboost.com",
        "startapp.com",
        "vungle.com",
        "ironsrc.com",
        "supersonicads.com",
        "adform.net",
        "smartadserver.com",
        "teads.tv",
        "sharethrough.com",
        "spotxchange.com",
        "yieldmo.com",
        "3lift.com",
        "casalemedia.com",
        "contextweb.com",
        "gumgum.com",
        "indexww.com",
        "lijit.com",
        "loopme.me",
        "media.net",
        "mgid.com",
        "nativeads.com",
        "onetag-sys.com",
        "popads.net",
        "propellerads.com",
        "revcontent.com",
        "smaato.net",
        "sonobi.com",
        "triplelift.com",
        "zemanta.com",
        "zedo.com",
        "adroll.com",
        "bidswitch.net",
        "bluekai.com",
        "demdex.net",
        "everesttech.net",
        "krxd.net",
        "mathtag.com",
        "ml314.com",
        "nexage.com",
        "rlcdn.com",
        "tapad.com",
        "tremorhub.com",
        "tynt.com",
        "vindicosuite.com",
        "yieldlab.net",
        "adition.com",
        "adkernel.com",
        "adspirit.de",
        "adtech.de",
        "emetriq.de",
        "flashtalking.com",
        "innity.com",
        "intellitxt.com",
        "kargo.com",
        "nativo.com",
        "plista.com",
        "serving-sys.com",
        "sizmek.com",
        "stickyadstv.com",
        "undertone.com",
        "vidible.tv",
        "yumenetworks.com"
    )

    /** Path fragments that are ads even on a first-party host. */
    private val pathMarks = listOf(
        "/ads/",
        "/adserver/",
        "/advert/",
        "/banners/",
        "/pagead/",
        "/popunder",
        "/prebid",
        "/adcall",
        "/adframe"
    )

    /** Hosts that must never be blocked even when the pattern above matches. */
    private val allowHosts = setOf(
        "www.google.com",
        "google.com",
        "accounts.google.com",
        "play.google.com",
        "youtube.com",
        "www.youtube.com",
        "i.ytimg.com",
        "yt3.ggpht.com",
        "gstatic.com",
        "www.gstatic.com",
        "apis.google.com",
        "connect.facebook.net",
        "static.xx.fbcdn.net",
        "scontent.xx.fbcdn.net"
    )

    fun blocked(url: String): Boolean {
        if (url.isEmpty()) return false
        val uri = try {
            URI(url)
        } catch (e: Exception) {
            return false
        }
        val host = uri.host?.lowercase() ?: return false
        if (allowHosts.contains(host)) return false
        for (h in hosts) {
            if (host == h || host.endsWith(".$h")) return true
        }
        val path = uri.path?.lowercase() ?: ""
        if (path.isEmpty()) return false
        for (m in pathMarks) {
            if (path.contains(m)) {
                // A first-party "/ads/" can be a page slug; only trust it on ad-looking hosts.
                return host.contains("ad") || host.contains("cdn") || host.contains("track")
            }
        }
        return false
    }

    /** Popups that are worth dropping instead of opening in a tab. */
    fun junkPopup(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.startsWith("about:blank")) return false
        if (blocked(lower)) return true
        val junk = listOf(
            "popunder",
            "onclickads",
            "adsterra",
            "propeller",
            "clickadu",
            "hilltopads",
            "exoclick",
            "juicyads",
            "trafficjunky",
            "adcash",
            "popads"
        )
        for (j in junk) if (lower.contains(j)) return true
        return false
    }

    /** Hides the leftovers: slots that the page built before the request was blocked. */
    val cosmeticJs: String = """
        (function(){
          try {
            var css = '.adsbygoogle,ins.adsbygoogle,[id^="google_ads"],[id^="div-gpt-ad"],' +
              '[id^="taboola-"],[class^="taboola-"],[id^="outbrain_widget"],[class*="outbrain-widget"],' +
              '[data-ad-slot],[data-ad-client],.ad-slot,.ad-banner,.ad-container,.ad-wrapper,' +
              '.sponsored-post,.sponsored-content,[class*="advert-"],[id*="banner-ad"],' +
              'iframe[src*="doubleclick"],iframe[src*="googlesyndication"],iframe[src*="adservice"]' +
              '{display:none !important;height:0 !important;width:0 !important;}';
            var s = document.createElement('style');
            s.setAttribute('data-mas-adblock','1');
            s.textContent = css;
            (document.head || document.documentElement).appendChild(s);
          } catch (e) {}
        })();
    """.trimIndent()

    /** Kills the page tricks that open windows without a tap. */
    val popupJs: String = """
        (function(){
          try {
            var blocked = 0;
            var realOpen = window.open;
            window.open = function(u){
              if (!u) return null;
              blocked++;
              return null;
            };
            document.addEventListener('click', function(ev){
              var a = ev.target && ev.target.closest ? ev.target.closest('a[target="_blank"]') : null;
              if (!a) return;
              var href = a.getAttribute('href') || '';
              if (href.indexOf('http') !== 0) return;
              ev.preventDefault();
              window.location.href = href;
            }, true);
          } catch (e) {}
        })();
    """.trimIndent()
}
