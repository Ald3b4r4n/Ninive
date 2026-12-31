package app.ninive.core

val adDomains = listOf(
    "zq7.online", "zq7.games", "magsrv.com", "ningposkidi.com", "googletagmanager.com",
    "adnimation.com", "adotmob.com", "ad-maven.com", "ad-maven.net", "adnium.com",
    "adtrafficquality.google", "adform.com", "clickadu.com", "popunderjs.com", "onclickalgo.com",
    "hilltopads.com", "juicyads.com", "trafficstars.com", "tsyndicate.com", "bidgear.com",
    "shopee.com.br", "shope.ee", "h47cd4.com", "popunder.net", "adsyndication.msn.com",
    "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
    "adservice.google.com", "adnxs.com", "adform.net", "adsrvr.org", "amazon-adsystem.com",
    "taboola.com", "outbrain.com", "criteo.com", "criteo.net", "pubmatic.com", "rubiconproject.com",
    "popads.net", "popcash.net", "propellerads.com", "adsterra.com", "exoclick.com", "onclicka.com",
    "trafficjunky.net", "adroll.com", "openx.net", "mgid.com", "monetag.com", "adskeeper.com"
)

// Keep top-level navigation separate from hosts serving scripts, frames and media.
class OnlinePolicy(val source: String) {
    val pages = when (source) {
        "archive.org" -> listOf("archive.org", "*.archive.org")
        "site.soquadrinhos.com" -> listOf(source, "soquadrinhos.com", "www.soquadrinhos.com")
        "br.comikey.com" -> listOf(source, "comikey.com", "www.comikey.com")
        else -> listOf(source, "www.$source")
    }
    val resources = pages + listOf("challenges.cloudflare.com") + when (source) {
        "archive.org" -> emptyList()
        "br.comikey.com" -> listOf("api.comikey.com", "media.comikey.com", "relay-us.comikey.com")
        "mangamillion.shueisha.co.jp" -> listOf("*.mangamillion.shueisha.co.jp")
        "site.soquadrinhos.com" -> listOf("*.site.soquadrinhos.com")
        else -> listOf("*.$source")
    }

    private fun matches(host: String, rule: String) =
        if (rule.startsWith("*.")) host.endsWith(rule.drop(1)) else host == rule

    fun blocked(host: String, navigation: Boolean = false, active: Boolean = false): Boolean {
        val name = host.lowercase().trimEnd('.')
        if (name.isEmpty() || adDomains.any { name == it || name.endsWith(".$it") }) return true
        if (navigation) return pages.none { matches(name, it) }
        return active && resources.none { matches(name, it) }
    }
}
