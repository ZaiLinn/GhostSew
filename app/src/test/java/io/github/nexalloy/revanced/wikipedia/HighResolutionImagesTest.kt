package io.github.nexalloy.revanced.wikipedia

import io.github.nexalloy.activity.defaultSettingsState
import io.github.nexalloy.activity.forHostVersion
import io.github.nexalloy.appPatchConfigurations
import io.github.nexalloy.revanced.wikipedia.reading.HighResolutionImages
import io.github.nexalloy.revanced.wikipedia.reading.highResolutionUrl
import kotlin.test.Test
import kotlin.test.assertEquals

class HighResolutionImagesTest {
    private val base = "https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/"
    private val photo = base + "500px-A%20B.JPG/500px-500px-A%20B.JPG?size=500px-#x"

    @Test fun changesOnlyThumbnailWidth() {
        assertEquals(photo.replace("/500px-500", "/1920px-500"), highResolutionUrl(photo))
        val svg = "https://thumb.wikimedia.org/wikipedia/en/thumb/1/12/Map.svg/200px-Map.svg.png"
        assertEquals(svg.replace("200px", "1920px"), highResolutionUrl(svg))
        assertEquals(highResolutionUrl(photo), highResolutionUrl(highResolutionUrl(photo)))
    }

    @Test fun preservesOriginalsIconsLargeImagesAndUnrelatedRequests() {
        for (url in listOf(
            base + "A.jpg/120px-A.jpg", base + "A.jpg/2560px-A.jpg", base + "A.jpg/1920px-A.jpg",
            base + "A.pdf/page1-500px-A.pdf.jpg", base + "A.webm/500px-A.webm.jpg",
            photo.replace("wikimedia.org", "wikimedia.org.example"), photo.replace("/thumb/", "/"),
            "https://example.org/?url=$photo", "file:///500px-A.jpg",
        )) assertEquals(url, highResolutionUrl(url))
    }

    @Test fun highResolutionImagesDefaultOnFor50625AndStayHiddenForUnknownVersions() {
        val info = appPatchConfigurations.single { it.appName == "Wikipedia" }
        val current = defaultSettingsState(info.forHostVersion(WIKIPEDIA_50625)).booleans
        val unknown = defaultSettingsState(info.forHostVersion(null)).booleans
        assertEquals(10, current.size)
        assertEquals(true, current[HighResolutionImages.name])
        assertEquals(current - HighResolutionImages.name, unknown)
    }
}
