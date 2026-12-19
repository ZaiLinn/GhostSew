package io.github.nexalloy.revanced.facebook.ad

import com.google.gson.JsonParser
import java.net.URLDecoder
import java.net.URLEncoder

internal object MarketplaceRequest {
    const val DROP = "\u0000drop-marketplace-ad"
    private val feedQueries = setOf("MarketplaceHomeFeedQueryRendererQuery", "MarketplaceHomeFeedPaginationQuery")
    private val adQueries = listOf("MarketplaceHomeFeedAds", "MarketplaceHomeFeedBoostedListingAds", "MarketplaceHomeFeedThemedAds")
    private val queryName = Regex("\\bquery\\s+([A-Za-z0-9_]+)")

    fun rewrite(body: String): String = runCatching {
        val parts = body.split('&')
        fun decode(value: String) = URLDecoder.decode(value, "UTF-8")
        val values = parts.associate { part ->
            decode(part.substringBefore('=')) to decode(part.substringAfter('=', ""))
        }
        val name = values["fb_api_req_friendly_name"] ?: values["friendly_name"]
            ?: queryName.find(values["query"] ?: body)?.groupValues?.get(1) ?: return body
        val operation = name.removePrefix("RelayFBNetwork_")
        if (adQueries.any { operation.startsWith(it) }) return DROP
        if (operation !in feedQueries) return body
        val variables = JsonParser.parseString(values["variables"] ?: return body).asJsonObject
        val flags = listOf("shouldSkipAdRequest", "shouldSkipBoostedListingAdRequest")
        if (flags.all { variables[it]?.asBoolean == true }) return body
        flags.forEach { variables.addProperty(it, true) }
        val replacement = URLEncoder.encode(variables.toString(), "UTF-8")
        parts.joinToString("&") { part ->
            if (decode(part.substringBefore('=')) == "variables") "${part.substringBefore('=')}=$replacement" else part
        }
    }.getOrDefault(body)
}
