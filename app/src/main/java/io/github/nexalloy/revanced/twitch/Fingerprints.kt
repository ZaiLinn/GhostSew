package io.github.nexalloy.revanced.twitch

import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.findFieldDirect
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
            usingStrings("websocketMessage", "data", "text")
            returnType("void")
        }
    }.single()
}

internal val twitchDeletedLine = findMethodDirect {
    findMethod { matcher {
        paramTypes("java.lang.String", "android.text.SpannedString", "android.content.Context",
            "tv.twitch.android.core.mvp.viewdelegate.EventDispatcher", "boolean")
        returnType("android.text.Spanned")
    } }.single()
}

internal val twitchChatGroupConstructor = findMethodDirect {
    val builder = findMethod { matcher {
        paramCount(21)
        usingStrings("<", ">")
    } }.single()
    builder.instructions.mapNotNull { it.methodRef }.single {
        it.name == "<init>" && it.paramTypeNames == List(5) { "java.lang.CharSequence" } + "boolean"
    }
}

// React Native keeps this exported getter name even when R8 renames both classes.
internal val twitchImageSourceGetter = findMethodDirect {
    findMethod { matcher {
        name("getImageSource\$ReactAndroid_release")
        paramCount(0)
    } }.single()
}

internal val twitchImageSourceConstructor = findMethodDirect {
    val owner = twitchImageSourceGetter(this).returnTypeName
    findMethod { matcher {
        declaredClass(owner)
        name("<init>")
        paramTypes("android.content.Context", "java.lang.String", "double", "double", null)
    } }.single { ctor ->
        ctor.instructions.any { it.methodRef?.descriptor == "Landroid/net/Uri;->parse(Ljava/lang/String;)Landroid/net/Uri;" }
    }
}

internal val twitchImageSourceUrl = findFieldDirect {
    val ctor = twitchImageSourceConstructor(this)
    val url = ctor.instructions.mapNotNull { instruction ->
        instruction.fieldRef?.takeIf {
            instruction.opcode == Opcode.IPUT_OBJECT.opCode &&
                it.className == ctor.declaredClassName && it.typeName == "java.lang.String"
        }?.descriptor
    }.distinct().single()
    ctor.declaredClass!!.fields.single { it.descriptor == url }
}
