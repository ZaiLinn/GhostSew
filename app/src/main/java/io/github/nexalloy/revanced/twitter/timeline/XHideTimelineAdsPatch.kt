package io.github.nexalloy.revanced.twitter.timeline

import io.github.nexalloy.patch

val XHideTimelineAds = patch(
    name = "Hide promoted posts",
    description = "Filters promoted posts, accounts and trends, Superhero, RTB and Jetfuel ads " +
        "and ad modules in timelines, search results and conversations.",
) {
    XTimelineFilter.filterPromoted = true
    installXTimelineFilter()
    installOptionalCapability("Timeline ad IDs and promoted accounts and trends") {
        dependsOn(XFilterEntries)
    }
}
