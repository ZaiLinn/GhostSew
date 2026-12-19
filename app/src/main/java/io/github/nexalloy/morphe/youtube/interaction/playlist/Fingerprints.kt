package io.github.nexalloy.morphe.youtube.interaction.playlist

import io.github.nexalloy.SkipTest
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.ResourceType
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.resourceLiteral

// Several row renderers bind the same handle. Audit their complete list below.
@SkipTest
private object PlaylistRowBindFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "drag_handle"),
        methodCall(name = "findViewById", location = MatchAfterImmediately()),
    ),
)

internal val playlistRowBindMethods = findMethodListDirect {
    PlaylistRowBindFingerprint.matchAll().map { it.method }
}
