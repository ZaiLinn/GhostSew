/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.patches.components;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Filters litho based components.
 * <p>
 * Callbacks to filter content are added using {@link #addIdentifierCallbacks(StringFilterGroup...)}
 * and {@link #addPathCallbacks(StringFilterGroup...)}.
 * <p>
 * To filter {@link FilterContentType#PROTOBUFFER} or {@link FilterContentType#ACCESSIBILITY}, first add a callback to
 * either an identifier or a path.
 * Then inside {@link #isFiltered(ContextInterface, String, String, CharSequence, byte[], BufferAsciiStrings, StringFilterGroup, FilterContentType, int)}
 * search for the buffer content using either a {@link ByteArrayFilterGroup} (if searching for 1 pattern)
 * or a {@link ByteArrayFilterGroupList} (if searching for more than 1 pattern).
 * <p>
 * All callbacks must be registered before the constructor completes.
 */
@SuppressWarnings("unused")
public abstract class Filter {

    public enum FilterContentType {
        IDENTIFIER,
        PATH,
        ACCESSIBILITY,
        PROTOBUFFER
    }

    /**
     * Identifier callbacks.  Do not add to this instance,
     * and instead use {@link #addIdentifierCallbacks(StringFilterGroup...)}.
     */
    public final List<StringFilterGroup> identifierCallbacks = new ArrayList<>();
    /**
     * Path callbacks. Do not add to this instance,
     * and instead use {@link #addPathCallbacks(StringFilterGroup...)}.
     */
    public final List<StringFilterGroup> pathCallbacks = new ArrayList<>();

    /**
     * If this filter only applies to components of the regular watch page (video player).
     * <p>
     * Patterns of such filters are kept in separate search trees that are not searched at
     * all while the watch page is not active, such as while scrolling the home feed.
     * This removes their matching cost from the layout of every non-watch-page component.
     * <p>
     * Only mark a filter as watch page only if all of its patterns are specific to the
     * watch page. When in doubt, leave the default so no component is left unfiltered.
     *
     * @return If this filter applies only to the watch page. Default is false.
     */
    public boolean isWatchPageOnly() {
        return false;
    }

    /**
     * Adds callbacks to {@link #isFiltered(ContextInterface, String, String, CharSequence, byte[], BufferAsciiStrings, StringFilterGroup, FilterContentType, int)}
     * if any of the groups are found.
     */
    protected final void addIdentifierCallbacks(StringFilterGroup... groups) {
        identifierCallbacks.addAll(Arrays.asList(groups));
    }

    /**
     * Adds callbacks to {@link #isFiltered(ContextInterface, String, String, CharSequence, byte[], BufferAsciiStrings, StringFilterGroup, FilterContentType, int)}
     * if any of the groups are found.
     */
    protected final void addPathCallbacks(StringFilterGroup... groups) {
        pathCallbacks.addAll(Arrays.asList(groups));
    }

    /** Cheap structural checks run before encoding the component or reading accessibility data. */
    protected boolean acceptsMatch(ContextInterface context, String identifier, CharSequence path, StringFilterGroup group,
                                   FilterContentType type, int index) {
        return acceptsMatch(identifier, path, group, type, index);
    }

    /** Filters that do not depend on the renderer share the same path check. */
    protected boolean acceptsMatch(String identifier, CharSequence path, StringFilterGroup group,
                                   FilterContentType type, int index) {
        return true;
    }

    /**
     * Called after an enabled filter has been matched.
     * Default implementation is to always filter the matched component and log the action.
     * Subclasses can perform additional or different checks if needed.
     * <p>
     * Method is called off the main thread. Implementations do not need to catch
     * unexpected exceptions and the calling code handles that.
     *
     * @param identifier    Litho identifier.
     * @param accessibility Accessibility string, or an empty string if not present for the component.
     * @param buffer        Protocol buffer.
     * @param asciiStrings  ASCII strings as found in the buffer, separated by a delimeter character.
     * @param matchedGroup  The actual filter that matched.
     * @param contentType   The type of content matched.
     * @param contentIndex  Matched index of the identifier or path.
     * @return True if the litho component should be filtered out.
     */
    public boolean isFiltered(ContextInterface contextInterface, String identifier, String accessibility,
                       CharSequence path, byte[] buffer, BufferAsciiStrings asciiStrings,
                       StringFilterGroup matchedGroup, FilterContentType contentType, int contentIndex) {
        return true;
    }
}
