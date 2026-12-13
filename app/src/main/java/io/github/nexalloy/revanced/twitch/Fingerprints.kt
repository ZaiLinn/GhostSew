package io.github.nexalloy.revanced.twitch

import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect

internal val twitchAdResponse = findMethodDirect {
    findMethod { matcher {
        usingStrings("failed to parse display ad response: ", "invalid display ad size")
        paramTypes("retrofit2.adapter.rxjava2.Result", "boolean")
    } }.single()
}

internal val twitchAdMeasures = findMethodListDirect {
    listOf("tv.twitch.android.shared.display.ads.DisplayAdContainer",
        "tv.twitch.android.shared.in_feed_ads.InFeedAdDisplayAdContainer").map { owner ->
        findMethod { matcher { declaredClass(owner); name("onMeasure"); paramTypes("int", "int"); returnType("void") } }.single()
    }
}

// This merged lambda's Headliner branch is verified against 32.2.0. Never replace
// its other branches: it also processes normal channel and chat data.
internal val twitchBrowseAd = findMethodDirect {
    findMethod { matcher { declaredClass("ajj"); name("invoke"); paramTypes("java.lang.Object"); returnType("java.lang.Object") } }.single()
}

internal val twitchVideoAdVast = findMethodDirect {
    findMethod { matcher { declaredClass("com.twitchrn.player.TwitchVideoAdView"); name("setVastXml"); paramTypes("java.lang.String"); returnType("void") } }.single()
}

internal val twitchWebSocketTextMessage = findMethodDirect {
    val listener = findClass {
        matcher {
            fields {
                addForType("com.facebook.react.modules.websocket.WebSocketModule")
                addForType("int")
            }
        }
    }.single()
    listener.findMethod {
        matcher {
            paramCount(2)
            paramTypes(null, "java.lang.String")
            returnType("void")
        }
    }.single()
}
