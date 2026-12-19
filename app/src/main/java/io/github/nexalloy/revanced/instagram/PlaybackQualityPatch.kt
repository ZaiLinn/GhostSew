package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

val InstagramPlaybackQuality = patch(
    name = "Highest quality for Reels and Explore",
    description = "Keeps the highest resolution video in each DASH track group. Uses more data and may buffer on slow connections.",
    supportedVersions = instagramVersions,
) {
    val source = ::heroVideoSourceValidation.memberOrNull?.declaringClass ?: return@patch
    // Hero VideoSource.toString labels args 5, 7, 8 and 9 as DashMPD, Origin, SubOrigin
    // and PrefetchOrigin on both 457 and 459. Change the input before Hero caches the tracks.
    val constructor = source.declaredConstructors.singleOrNull {
        val types = it.parameterTypes
        types.size == 20 && types.take(2).all { type -> type.name == "android.net.Uri" } &&
            (4..12).all { index -> types[index] == String::class.java } &&
            types[13] == List::class.java && types[14] == Map::class.java
    } ?: return@patch
    constructor.hookMethod {
        before { param ->
            val manifest = param.args[5] as? String ?: return@before
            if ((7..9).any { isReelsOrExplore(param.args[it] as? String) }) {
                param.args[5] = highestVideoManifest(manifest)
            }
        }
    }
    Logger.printInfo { "Highest quality for Reels and Explore installed" }
}

internal val heroVideoSourceValidation = findMethodDirect {
    findMethod {
        matcher { strings("Progressive with MPD", "VOD with null url and empty manifest") }
    }.single()
}

internal fun isReelsOrExplore(origin: String?): Boolean =
    origin != null && origin.lowercase().split('_', '.', ':', '/').any {
        it == "clips" || it == "reels" || it == "explore"
    }

private fun Element.childrenNamed(name: String): List<Element> =
    generateSequence(firstChild) { it.nextSibling }.filterIsInstance<Element>()
        .filter { it.localName == name }.toList()

internal fun highestVideoManifest(xml: String): String {
    if ("<MPD" !in xml || "<!DOCTYPE" in xml || "<!ENTITY" in xml) return xml
    return runCatching {
        val document = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
        }.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val root = document.documentElement
        if (root.localName != "MPD" || root.getAttribute("type") == "dynamic") return xml
        var changed = false
        for (period in root.childrenNamed("Period")) {
            for (group in period.childrenNamed("AdaptationSet")) {
                val tracks = group.childrenNamed("Representation")
                if (tracks.size < 2) continue
                fun Element.attr(key: String) = getAttribute(key).ifEmpty { group.getAttribute(key) }
                if (!tracks.all { it.attr("mimeType").startsWith("video/") || it.attr("contentType") == "video" }) continue
                // Preserve alternative codec families so unsupported codecs can still fall back.
                for (family in tracks.groupBy { it.attr("codecs").substringBefore('.') }.values) {
                    if (family.size < 2) continue
                    fun Element.number(key: String) = attr(key).toIntOrNull()?.takeIf { it > 0 }
                    if (family.any { it.number("width") == null || it.number("height") == null }) continue
                    val best = family.maxWith(compareBy<Element>(
                        { it.number("width")!!.toLong() * it.number("height")!! },
                        { it.number("bandwidth") ?: 0 },
                    ))
                    family.filter { it !== best }.forEach { group.removeChild(it) }
                    changed = true
                }
            }
        }
        if (!changed) return xml
        val writer = StringWriter()
        TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes")
        }.transform(DOMSource(document), StreamResult(writer))
        writer.toString()
    }.getOrDefault(xml)
}
