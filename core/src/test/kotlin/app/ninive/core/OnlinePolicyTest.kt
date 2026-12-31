package app.ninive.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnlinePolicyTest {
    private val sources = listOf("nozomanu-fushi.online", "comix.li", "br.comikey.com",
        "manhwa18.cc", "mangamillion.shueisha.co.jp", "site.soquadrinhos.com", "archive.org")

    @Test fun denyReportedAdsEvenAsImages() {
        for (source in sources) {
            val policy = OnlinePolicy(source)
            for (host in listOf("vip.zq7.online", "ZQ7.GAMES.", "s.shopee.com.br", "H47CD4.COM.",
                    "a.magsrv.com", "cd.ningposkidi.com")) {
                assertTrue(policy.blocked(host))
                assertTrue(policy.blocked(host, navigation = true))
            }
        }
    }

    @Test fun restrictNavigationAndActiveContentOnAllSources() {
        for (source in sources) {
            val policy = OnlinePolicy(source)
            for (host in listOf("new-ad.example", "$source.example", "fake$source", "")) {
                assertTrue(policy.blocked(host, navigation = true))
                assertTrue(policy.blocked(host, active = true))
            }
            assertFalse(policy.blocked(source, navigation = true))
            assertFalse(policy.blocked(source, active = true))
            assertFalse(policy.blocked("images.example.org"))
            assertFalse(policy.blocked("challenges.cloudflare.com", active = true))
            assertTrue(policy.blocked("challenges.cloudflare.com", navigation = true))
        }
    }

    @Test fun preserveReaderResourcesAndArchiveDownloads() {
        assertFalse(OnlinePolicy("archive.org").blocked("ia800001.us.archive.org", navigation = true))
        assertFalse(OnlinePolicy("br.comikey.com").blocked("media.comikey.com", active = true))
        assertFalse(OnlinePolicy("comix.li").blocked("assets.comix.li", active = true))
        assertTrue(OnlinePolicy("manhwa18.cc").blocked("comix.li", navigation = true))
    }
}
