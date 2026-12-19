/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5074
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.videosforyou

import io.github.nexalloy.RequireAppVersion
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.string

@RequireAppVersion(minVersion = "2026.40.0")
internal object VideoCarouselSectionKeyFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = emptyList(),
    filters = listOf(
        string("video_carousel_section_"),
    ),
)

@RequireAppVersion(minVersion = "2026.40.0")
internal object VideoCarouselSectionComposeMethodFingerprint : Fingerprint(
    classFingerprint = VideoCarouselSectionKeyFingerprint,
    returnType = "V",
    parameters = listOf("L", "L", "I"),
)
