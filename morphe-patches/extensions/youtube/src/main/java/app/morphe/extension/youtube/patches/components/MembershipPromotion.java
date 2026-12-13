package app.morphe.extension.youtube.patches.components;

/** Match a channel membership discovery shelf, never the membership badge alone. */
final class MembershipPromotion {
    private MembershipPromotion() {}

    static boolean matches(String element) {
        // Reuse the parser's cached text. Both the title and browse id share this suffix.
        if (!element.contains("memberships")) return false;

        // The Explore button can also be a command without a browse id.
        boolean title = element.contains("Get more from memberships");
        if (title && element.contains("Explore now")) return true;

        // A destination link by itself can occur in navigation menus. Require the
        // promotion header or a shelf with the members-only icon for localized UIs.
        if (!element.contains("FEchannel_memberships")) return false;
        if (title) return true;
        return (element.contains("horizontal_shelf.") || element.contains("horizontal_shelf_slots.")
                || element.contains("mixed_content_shelf."))
                && (element.contains("yt_fill_experimental_star_circle")
                    || element.contains("yt_fill_memberships_black"));
    }
}
