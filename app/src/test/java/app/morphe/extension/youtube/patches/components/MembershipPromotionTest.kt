package app.morphe.extension.youtube.patches.components

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MembershipPromotionTest {
    @Test
    fun hidesMembershipDiscoveryCard() {
        assertTrue(MembershipPromotion.matches("Get more from memberships\u0000Featured\u0000Members only\u0000Explore now"))
        assertTrue(MembershipPromotion.matches("horizontal_shelf_slots.e\u0000FEchannel_memberships\u0000yt_fill_experimental_star_circle"))
    }

    @Test
    fun keepsOrdinaryRecommendationsAndMemberContent() {
        for (element in listOf(
            "lockup.e Members only yt_fill_experimental_star_circle",
            "horizontal_shelf.e Members only yt_fill_memberships_black",
            "horizontal_shelf_slots.e Explore now",
            "menu.e FEchannel_memberships",
            "lockup.e Get more from memberships",
            "member_recognition_shelf.e"
        )) assertFalse(MembershipPromotion.matches(element), element)
    }
}
