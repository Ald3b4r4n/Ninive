package app.ninive.core

val adDomains = listOf(
    "shopee.com.br", "shope.ee", "h47cd4.com", "popunder.net", "adsyndication.msn.com",
    "doubleclick.net", "googlesyndication.com", "googleadservices.com", "googletagservices.com",
    "adservice.google.com", "adnxs.com", "adform.net", "adsrvr.org", "amazon-adsystem.com",
    "taboola.com", "outbrain.com", "criteo.com", "criteo.net", "pubmatic.com", "rubiconproject.com",
    "popads.net", "popcash.net", "propellerads.com", "adsterra.com", "exoclick.com", "onclicka.com",
    "trafficjunky.net", "adroll.com", "openx.net", "mgid.com", "monetag.com", "adskeeper.com"
)

fun isComix(host: String): Boolean {
    val name = host.lowercase().trimEnd('.')
    return name == "comix.li" || name.endsWith(".comix.li")
}

fun blockOnlineHost(host: String, comix: Boolean, navigation: Boolean, script: Boolean): Boolean {
    val name = host.lowercase().trimEnd('.')
    if (name.isEmpty() || adDomains.any { name == it || name.endsWith(".$it") }) return true
    if (!comix || isComix(name)) return false
    if (navigation) return true
    return script && name != "challenges.cloudflare.com"
}
