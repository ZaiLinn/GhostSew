package io.github.nexalloy.revanced.facebook.download

import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals

class FacebookMediaModelsTest {
    class Tree(val urls: Map<String, String> = emptyMap()) {
        val nodes = mutableMapOf<String, Tree>()
        val lists = mutableMapOf<String, List<Tree>>()
        fun getTree(key: Int) = nodes.entries.singleOrNull { it.key.hashCode() == key }?.value
        fun getTreeList(key: Int) = lists.entries.singleOrNull { it.key.hashCode() == key }?.value
        fun getString(key: Int) = urls.entries.singleOrNull { it.key.hashCode() == key }?.value
        fun isValidGraphServicesJNIModel() = true
    }

    @Test fun feedReadsAttachmentListsAndPrefersHd() {
        val hd = "https://video.example.fbcdn.net/hd.mp4"
        val sd = "https://video.example.fbcdn.net/sd.mp4"
        val video = Tree(mapOf("playable_url" to sd, "hd_playable_url" to hd))
        val attachment = Tree().apply { nodes["media"] = video }
        val album = Tree().apply { lists["subattachments"] = listOf(attachment) }
        val post = Tree().apply { lists["attachments"] = listOf(album, attachment) }
        val shared = Tree().apply { nodes["attached_story"] = post }
        assertEquals(listOf(URI(hd), URI(sd)), FacebookMediaModels(Tree::class.java).feedVideoUrls(shared))
    }
}
