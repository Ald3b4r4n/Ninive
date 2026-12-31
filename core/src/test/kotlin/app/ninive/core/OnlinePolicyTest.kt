package app.ninive.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnlinePolicyTest {
    @Test fun reportedAds() {
        for (host in listOf("s.shopee.com.br", "H47CD4.COM.", "cdn.h47cd4.com")) {
            assertTrue(blockOnlineHost(host, false, true, false))
            assertTrue(blockOnlineHost(host, true, false, false))
        }
    }

    @Test fun protectComixNavigation() {
        assertTrue(isComix("www.comix.li"))
        for (host in listOf("example.org", "comix.li.example.org", "fakecomix.li")) {
            assertTrue(blockOnlineHost(host, true, true, false))
            assertTrue(blockOnlineHost(host, true, false, true))
        }
    }

    @Test fun preserveReading() {
        assertFalse(blockOnlineHost("comix.li", true, true, false))
        assertFalse(blockOnlineHost("assets.comix.li", true, false, true))
        assertFalse(blockOnlineHost("images.example.org", true, false, false))
        assertFalse(blockOnlineHost("challenges.cloudflare.com", true, false, true))
        assertFalse(blockOnlineHost("archive.org", false, true, false))
    }
}
