/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6493
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.viewedposts

import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.StrictQuery
import io.github.nexalloy.morphe.instanceOf

/**
 * Marks a post as read when the user opens it.
 */
@StrictQuery
internal object MarkLinkAsReadFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "Ljava/lang/String;",
        "Lkotlin/coroutines/jvm/internal/ContinuationImpl;",
    ),
    filters = listOf(
        instanceOf("Lcom/reddit/link/impl/data/repository/RedditLinkRepository\$markLinkAsRead\$1;"),
    ),
)

/**
 * Marks posts as seen when they are visible in a feed.
 */
@StrictQuery
internal object MarkLinksAsSeenFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "Ljava/util/List;",
        "Lkotlin/coroutines/jvm/internal/ContinuationImpl;",
    ),
    filters = listOf(
        instanceOf("Lcom/reddit/link/impl/data/repository/RedditLinkRepository\$markLinksAsSeen\$1;"),
    ),
)

/**
 * Sets the active session, also when the app starts.
 */
internal object SwitchSessionFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "Lcom/reddit/session/Session;",
        "Z",
        "Z",
        "Z",
        "Lcom/reddit/session/manager/storage/ExplicitLogoutStateChange;",
    ),
    strings = listOf("active_session_mode"),
)
