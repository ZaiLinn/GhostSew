package io.github.nexalloy.revanced.facebook.ad

import com.google.gson.JsonParser
import java.net.URLDecoder
import java.net.URLEncoder
import org.junit.jupiter.api.Test
import kotlin.test.*

class MarketplaceRequestTest {
    @Test fun `enables skip flags without losing other variables or form fields`() {
        val body = "fb_api_req_friendly_name=MarketplaceHomeFeedPaginationQuery&variables=" +
            URLEncoder.encode("""{"cursor":"page+two","count":12,"shouldSkipAdRequest":false}""", "UTF-8") + "&other=keep%2Bthis"
        val result = MarketplaceRequest.rewrite(body)
        assertTrue(result.endsWith("&other=keep%2Bthis"))
        val variables = JsonParser.parseString(URLDecoder.decode(result.substringAfter("variables=").substringBefore('&'), "UTF-8")).asJsonObject
        assertEquals("page+two", variables["cursor"].asString)
        assertEquals(12, variables["count"].asInt)
        assertTrue(variables["shouldSkipAdRequest"].asBoolean)
        assertTrue(variables["shouldSkipBoostedListingAdRequest"].asBoolean)
        assertEquals(result, MarketplaceRequest.rewrite(result))
    }

    @Test fun `blocks ad query with current and legacy names`() {
        for (name in listOf("MarketplaceHomeFeedAdsQueryRendererQuery", "RelayFBNetwork_MarketplaceHomeFeedAdsPaginationQuery")) {
            assertEquals(MarketplaceRequest.DROP, MarketplaceRequest.rewrite("fb_api_req_friendly_name=$name&variables=%7B%7D"))
        }
    }

    @Test fun relayFeedQueriesAlsoSkipSponsoredListings() {
        val request = "friendly_name=RelayFBNetwork_MarketplaceHomeFeedQueryRendererQuery&variables=%7B%7D"
        val result = URLDecoder.decode(MarketplaceRequest.rewrite(request), "UTF-8")
        assertContains(result, "\"shouldSkipAdRequest\":true")
        assertContains(result, "\"shouldSkipBoostedListingAdRequest\":true")
    }

    @Test fun `ordinary query containing ad words in data is preserved`() {
        val body = "fb_api_req_friendly_name=SearchQuery&variables=MarketplaceHomeFeedAds"
        assertEquals(body, MarketplaceRequest.rewrite(body))
    }

    @Test fun `malformed and unknown requests are preserved`() {
        for (body in listOf("variables=%GG", "fb_api_req_friendly_name=MarketplaceHomeFeedPaginationQuery&variables=no-json", "doc_id=123&variables=%7B%7D")) {
            assertEquals(body, MarketplaceRequest.rewrite(body))
        }
    }
}
