package io.github.nexalloy.revanced.instagram

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InstagramAdFilterTest {
    private enum class Kind {
        AD, MULTI_ADS, AD_PE_CONSIDERATION_MIDCARD, NETEGO_AD4AD, NETEGO_AD4AD_CREATORS,
        NETEGO_AD4AD_ACQUISITION, ORGANIC, AD_PREVIEW, SUGGESTED_USERS, MIDCARD, SCREENTIME_MIDCARD
    }
    private class Reel(val kind: Kind)
    private class Ambiguous(val first: Kind, val second: Kind)

    @Test fun filtersAdRowsWithoutChangingOriginalPage() {
        val ads = Kind.entries.take(6).map(::Reel)
        val keep = Kind.entries.drop(6).map(::Reel) + listOf(null, Any(), Ambiguous(Kind.AD, Kind.ORGANIC))
        val page = keep.take(1) + ads + keep.drop(1)
        assertEquals(keep, withoutReelsAds(page))
        assertEquals(keep.size + ads.size, page.size)
        assertTrue(withoutReelsAds(ads)!!.isEmpty())
        assertNull(withoutReelsAds(keep))
        assertNull(withoutReelsAds(emptyList<Any>()))
    }
}
