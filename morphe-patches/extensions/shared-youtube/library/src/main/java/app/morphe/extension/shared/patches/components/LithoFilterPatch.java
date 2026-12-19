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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringTrieSearch;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.ElementProtoParserPatch;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

@SuppressWarnings("unused")
public final class LithoFilterPatch {
    private static volatile Consumer<Object> filteredListItemMarker = item -> {};

    public static void setFilteredListItemMarker(Consumer<Object> marker) {
        filteredListItemMarker = marker;
    }

    /**
     * What {@link SharedYouTubeSettings#DEBUG_LITHO} logs of each Litho component.
     */
    public enum LithoLogging {
        DISABLED,
        /**
         * Identifier, accessibility and path.
         */
        PATH,
        /**
         * Identifier, accessibility, path and the strings of the buffer.
         */
        PATH_AND_BUFFER
    }

    /**
     * Simple wrapper to pass the litho parameters through the prefix search,
     * computing accessibility string and buffer ascii strings lazily only when needed.
     */
    static final class LithoFilterParameters {
        final ContextInterface contextInterface;
        final String identifier;
        final CharSequence path;
        @Nullable
        private final Object button;
        private final ElementReader reader;
        private String accessibility;
        @Nullable
        private final Object element;
        @Nullable
        private byte[] buffer;
        private BufferAsciiStrings asciiStrings;

        LithoFilterParameters(ContextInterface contextInterface,
                              String identifier,
                              CharSequence path,
                              @Nullable Object button,
                              ElementReader reader,
                              @Nullable Object element) {
            this.contextInterface = contextInterface;
            this.identifier = identifier;
            this.path = path;
            this.button = button;
            this.reader = reader;
            this.element = element;
        }

        boolean matches(Filter filter, StringFilterGroup group, Filter.FilterContentType type, int index) {
            return filter.acceptsMatch(contextInterface, identifier, path, group, type, index)
                    && filter.isFiltered(contextInterface, identifier, accessibility(), path,
                            buffer(), asciiStrings(), group, type, index);
        }

        /**
         * The bytes of the element are encoded from its native message only when a filter
         * of a matched identifier or path needs them. Every layout converts all its elements,
         * and encoding each of them made every layout much slower.
         */
        public byte[] buffer() {
            if (buffer == null) {
                byte[] bytes = element == null ? null : reader.bytes(element);
                // Use an empty buffer if there is none, so the litho id/path filters that do not use a buffer still work.
                buffer = bytes == null ? EMPTY_BYTE_ARRAY : bytes;
            }
            return buffer;
        }

        public String accessibility() {
            if (button == null) return "";
            if (accessibility == null) {
                String accessibilityId = reader.accessibilityId(button);
                String accessibilityText = reader.accessibilityText(button);
                if (accessibilityText != null && !accessibilityText.isBlank()) {
                    accessibility = accessibilityId + '|' + accessibilityText;
                } else if (accessibilityId != null && !accessibilityId.isBlank()) {
                    accessibility = accessibilityId;
                } else {
                    accessibility = "";
                }
            }
            return accessibility;
        }

        public BufferAsciiStrings asciiStrings() {
            if (asciiStrings == null) {
                asciiStrings = new BufferAsciiStrings(buffer());
            }
            return asciiStrings;
        }

        @NonNull
        @Override
        public String toString() {
            String acc = accessibility();
            StringBuilder builder = new StringBuilder(identifier.length() + path.length() + acc.length());

            builder.append("ID: ");
            builder.append(identifier);
            if (!acc.isEmpty()) {
                // AccessibilityId and AccessibilityText are pieces of BufferStrings.
                builder.append(" Accessibility: ");
                builder.append(acc);
            }
            builder.append(" Path: ");
            builder.append(path);
            if (SharedYouTubeSettings.DEBUG_LITHO.get() == LithoLogging.PATH_AND_BUFFER) {
                builder.append(" BufferStrings: ");
                builder.append(asciiStrings().getStrings());
            }

            return builder.toString();
        }
    }

    /** The bytecode patch implements this interface directly on the native message. */
    public interface ElementBytesInterface {
        byte[] patch_getElementBytes();
    }

    /** A single host adapter shared by all conversions. Only matching filters and debug logs need these values. */
    public interface ElementReader {
        @Nullable byte[] bytes(Object element);
        @Nullable String accessibilityId(Object button);
        @Nullable String accessibilityText(Object button);
    }

    /**
     * Interface added to the decorator that holds the item of a list, such as the feed.
     */
    public interface ListItemDecoratorInterface {
        @Nullable
        Object patch_getListItem();
    }

    /**
     * Interface added to the sections of the lists, such as the feed or the related videos.
     */
    public interface ListSectionInterface {
        /**
         * Removes the item from the section, which lays itself out again without it.
         * The rows of the grids are laid out again too, also when the section is no longer a grid.
         * The sections that put their lists in the order that fills the rows of the grid, such as
         * the feed of the tablet layout, remove the list that holds only the item, and put the
         * other lists in order again.
         *
         * @return If the section has the item.
         */
        boolean patch_removeListItem(Object item);
    }

    /**
     * Litho layout fixed thread pool size override.
     * <p>
     * Unpatched YouTube uses a layout fixed thread pool between 1 and 3 threads:
     * <pre>
     * 1 thread - > Device has less than 6 cores
     * 2 threads -> Device has over 6 cores and less than 6GB of memory
     * 3 threads -> Device has over 6 cores and more than 6GB of memory
     * </pre>
     *
     * Using more than 1 thread causes layout issues such as the 'You' tab watch/playlist shelf
     * that is sometimes incorrectly hidden (Morphe is not hiding it), and seems to
     * fix a race issue if using the active navigation tab status with litho filtering.
     */
    private static final int LITHO_LAYOUT_THREAD_POOL_SIZE = 1;

    private static final byte[] EMPTY_BYTE_ARRAY = new byte[0];

    /**
     * Protobuf key of the StyleSheet extension (484616221) of the element properties,
     * the stylesheet the CSS classes of the element are resolved with.
     */
    private static final ByteArrayFilterGroup STYLE_SHEET = new ByteArrayFilterGroup(
            null,
            new byte[]{(byte) 0xEA, (byte) 0x81, (byte) 0xD5, (byte) 0xB8, 0x0E}
    );

    /**
     * Protobuf key of the ClassProperties extension (503223997) of the element properties,
     * the CSS classes of the element.
     */
    private static final ByteArrayFilterGroup CLASS_PROPERTIES = new ByteArrayFilterGroup(
            null,
            new byte[]{(byte) 0xEA, (byte) 0xEB, (byte) 0xD2, (byte) 0xFF, 0x0E}
    );

    /** A child-only filter must leave CSS roots intact. They cannot fall back to Litho. */
    public static boolean requiresRenderNext(byte[] element) {
        return STYLE_SHEET.check(element).isFiltered() && CLASS_PROPERTIES.check(element).isFiltered();
    }

    // Called under the registry lock. A feed can register many lists in one layout.
    // Sweep on growth instead of scanning every live reference on every insertion.
    static final class WeakRegistry<T> {
        final ArrayList<WeakReference<T>> entries = new ArrayList<>();
        private int nextSweep = 32;

        void add(T value) {
            if (entries.size() >= nextSweep) {
                entries.removeIf(reference -> reference.get() == null);
                nextSweep = entries.size() + Math.max(32, entries.size() / 2);
            }
            entries.add(new WeakReference<>(value));
        }
    }

    /**
     * Observable lists that hold the items of the lists, such as the feed.
     * The lists use the equality of their content, so they are kept by reference instead of in a set.
     */
    private static final WeakRegistry<List<?>> observableLists = new WeakRegistry<>();

    /**
     * Sections of the lists, such as the feed or the related videos, that hold the items.
     */
    private static final WeakRegistry<ListSectionInterface> listSections = new WeakRegistry<>();

    /**
     * Positions of the items removed from the lists, by the observer that keeps the scroll position of the list.
     * Each entry is the position and the count of the removed items, in the order they were removed.
     * Only used on the main thread.
     */
    private static final Map<Object, List<int[]>> removedListItemPositions = new WeakHashMap<>();

    /**
     * If the item of a filtered element is being removed from its list. Only used on the main thread.
     */
    private static boolean isRemovingListItem;

    /**
     * Path of the position of an item in its grid in the element of the item, such as a Short of the grid of Shorts
     * of the search results (shorts_video_cell.eml). The element lays the item out for the column of its position.
     */
    private static final int[] GRID_ITEM_POSITION_PATH = {1, 168777401, 5, 519005951, 17, 16};

    private static final StringTrieSearch contextSearchTree = new StringTrieSearch();
    private static final StringTrieSearch pathSearchTree = new StringTrieSearch();
    private static final StringTrieSearch identifierSearchTree = new StringTrieSearch();

    /**
     * Search trees of the filters that apply only to the watch page, which are not
     * searched at all while the watch page is not active.
     */
    private static final StringTrieSearch watchPagePathSearchTree = new StringTrieSearch();
    private static final StringTrieSearch watchPageIdentifierSearchTree = new StringTrieSearch();

    /**
     * If the regular watch page (video player) is active.
     * Set by the app from its player type. Read from the litho layout threads.
     * <p>
     * The app must keep this in sync with its own player state before it registers any
     * watch page only filter: YouTube wires it from its PlayerType, and an app that has
     * no player state of its own (such as YouTube Music today) must either add the wiring
     * or leave the scope unused, because the flag defaults to an inactive watch page.
     */
    private static volatile boolean isWatchPageActive;

    /**
     * Injection point.
     * Called by the app when its player type changes.
     */
    public static void setWatchPageActive(boolean active) {
        isWatchPageActive = active;
    }

    /**
     * Instrumentation counters of the filter search, so the search volume, the number of
     * filtered components, and the effect of the watch page scope gating can be observed
     * on a device without profiling. Counting an atomic long per component is negligible
     * next to the search itself, and the log line is throttled to at most one per minute.
     */
    private static final java.util.concurrent.atomic.AtomicLong searchedCount =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong filteredCount =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong watchPageFilteredCount =
            new java.util.concurrent.atomic.AtomicLong();
    private static volatile long lastStatsLoggedAt;

    private static final long STATS_LOG_SEARCH_INTERVAL = 1024L;
    private static final long STATS_LOG_INTERVAL_MS = 60_000L;

    private static void maybeLogFilterStats(long searches) {
        if (searches % STATS_LOG_SEARCH_INTERVAL != 0) return;

        final long now = System.currentTimeMillis();
        if (now - lastStatsLoggedAt < STATS_LOG_INTERVAL_MS) return;
        lastStatsLoggedAt = now;

        Logger.printInfo(() -> "Litho filter stats: searched=" + searchedCount.get()
                + ", filtered=" + filteredCount.get()
                + ", watchPageFiltered=" + watchPageFilteredCount.get()
                + ", watchPageActive=" + isWatchPageActive);
    }

    // custom change
    public static void addFilter(Filter filter) {
        if (filter.isWatchPageOnly()) {
            filterUsingCallbacks(watchPageIdentifierSearchTree, filter,
                    filter.identifierCallbacks, Filter.FilterContentType.IDENTIFIER);
            filterUsingCallbacks(watchPagePathSearchTree, filter,
                    filter.pathCallbacks, Filter.FilterContentType.PATH);
        } else {
            filterUsingCallbacks(identifierSearchTree, filter,
                    filter.identifierCallbacks, Filter.FilterContentType.IDENTIFIER);
            filterUsingCallbacks(pathSearchTree, filter,
                    filter.pathCallbacks, Filter.FilterContentType.PATH);
        }

        Logger.printDebug(() -> "Using: "
                + identifierSearchTree.numberOfPatterns() + " identifier filters"
                + " (" + identifierSearchTree.getEstimatedMemorySize() + " KB), "
                + pathSearchTree.numberOfPatterns() + " path filters"
                + " (" + pathSearchTree.getEstimatedMemorySize() + " KB), "
                + watchPageIdentifierSearchTree.numberOfPatterns() + " watch page identifier filters"
                + " (" + watchPageIdentifierSearchTree.getEstimatedMemorySize() + " KB), "
                + watchPagePathSearchTree.numberOfPatterns() + " watch page path filters"
                + " (" + watchPagePathSearchTree.getEstimatedMemorySize() + " KB)");
    }

    private static void filterUsingCallbacks(StringTrieSearch pathSearchTree,
                                             Filter filter, List<StringFilterGroup> groups,
                                             Filter.FilterContentType type) {
        String filterSimpleName = filter.getClass().getSimpleName();

        for (StringFilterGroup group : groups) {
            if (!group.includeInSearch()) {
                continue;
            }

            for (CharSequence pattern : group.filters) {
                pathSearchTree.addPattern(pattern, (textSearched, matchedStartIndex,
                                                    matchedLength, callbackParameter) -> {
                            try {
                                if (!group.isEnabled()) return false;

                                LithoFilterParameters parameters = (LithoFilterParameters) callbackParameter;
                                final boolean isFiltered = parameters.matches(filter, group, type, matchedStartIndex);

                                if (isFiltered) {
                                    Logger.printDebug(() -> type == Filter.FilterContentType.IDENTIFIER
                                            ? filterSimpleName + " filtered identifier: " + parameters.identifier
                                            : filterSimpleName + " filtered path: " + parameters.path);
                                }

                                return isFiltered;
                            } catch (Exception ex) {
                                // Returning false continues the search with the other filters.
                                Logger.printException(() -> filterSimpleName + " isFiltered failure", ex);
                                return false;
                            }
                        }
                );
            }
        }
    }

    /**
     * Injection point.
     *
     * @param element The native message of the element, whose bytes are encoded only if a filter needs them.
     */
    public static boolean isFiltered(ContextInterface contextInterface, @Nullable Object element,
                                     @Nullable String accessibilityId, @Nullable String accessibilityText) {
        if (accessibilityId == null && accessibilityText == null) {
            return isFilteredLazy(contextInterface, element, null, InjectedReader.EMPTY);
        }
        InjectedReader reader = new InjectedReader(accessibilityId, accessibilityText);
        return isFilteredLazy(contextInterface, element, reader, reader);
    }

    private record InjectedReader(String id, String text) implements ElementReader {
        static final InjectedReader EMPTY = new InjectedReader(null, null);

        @Override public byte[] bytes(Object element) {
            return element instanceof ElementBytesInterface message ? message.patch_getElementBytes() : null;
        }

        @Override public String accessibilityId(Object button) { return id; }
        @Override public String accessibilityText(Object button) { return text; }
    }

    public static boolean isFilteredLazy(ContextInterface contextInterface, @Nullable Object element,
                                         @Nullable Object button, ElementReader reader) {
        try {
            String identifier = contextInterface.patch_getIdentifier();
            StringBuilder pathBuilder = contextInterface.patch_getPathBuilder();
            if (Utils.isEmpty(identifier) || Utils.isEmpty(pathBuilder)) {
                return false;
            }

            LithoFilterParameters parameter = new LithoFilterParameters(
                    contextInterface, identifier, pathBuilder,
                    button, reader, element);
            if (SharedYouTubeSettings.DEBUG_LITHO.get() != LithoLogging.DISABLED) {
                Logger.printDebug(() -> "Searching " + parameter);
            }

            maybeLogFilterStats(searchedCount.incrementAndGet());

            final boolean globalMatched = identifierSearchTree.matches(identifier, parameter)
                    || pathSearchTree.matches(pathBuilder, parameter);
            // Watch page filters are not searched while the watch page is not active,
            // such as while scrolling the home feed.
            final boolean watchPageMatched = !globalMatched && isWatchPageActive
                    && (watchPageIdentifierSearchTree.matches(identifier, parameter)
                    || watchPagePathSearchTree.matches(pathBuilder, parameter));
            if (globalMatched || watchPageMatched) {
                if (watchPageMatched) {
                    watchPageFilteredCount.incrementAndGet();
                } else {
                    filteredCount.incrementAndGet();
                }
                if (isElementRoot(identifier, pathBuilder)) {
                    removeFilteredElementListItem(contextInterface);
                }
                return true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "isFiltered failure", ex);
        }

        return false;
    }

    // Root components use 'identifier|CellType|' or, for templates, just 'identifier|'.
    static boolean isElementRoot(String identifier, StringBuilder path) {
        int length = identifier.length();
        if (path.length() <= length || path.charAt(length) != '|' || !Utils.startsWith(path, identifier)) {
            return false;
        }
        int separator = path.indexOf("|", length + 1);
        return separator == path.length() - 1 || path.length() == length + 1;
    }

    /** Reads the bytes of the RenderNext element that the app checks. */
    private static final ElementReader RENDER_NEXT_READER = new ElementReader() {
        @Override
        public byte[] bytes(Object element) {
            return element instanceof byte[] bytes ? bytes : null;
        }

        @Override
        public String accessibilityId(Object button) {
            return null;
        }

        @Override
        public String accessibilityText(Object button) {
            return null;
        }
    };

    /**
     * Injection point.
     * Called when the app checks if RenderNext draws an element of a list, such as the feed, instead of Litho.
     * <p>
     * The Litho filters don't see the elements that RenderNext draws, because RenderNext keeps the components
     * of an element in its native code. An element that a filter hides as a whole, such as an ad, is drawn
     * with Litho instead, and the filter then hides it as any other element.
     * <p>
     * Litho builds the whole element before the filter hides it, and crashes if the element is styled with CSS
     * that it can't resolve. So such an element is never drawn with Litho, and its item is removed from the list.
     * The other elements are not removed here, as the filters can decide otherwise once the element is shown,
     * such as by the selected tab.
     *
     * @param element The bytes of the element, which the check reads.
     * @return The element, or empty bytes to draw the element with Litho.
     */
    public static byte[] getRenderNextElement(byte[] element) {
        try {
            ContextInterface context = ElementHostsPatch.getElementContext(element);
            if (context == null) {
                return element;
            }

            // RenderNext only has the identifier of the element, which is also the path of its root component.
            String identifier = context.patch_getIdentifier();
            StringBuilder pathBuilder = context.patch_getPathBuilder();
            LithoFilterParameters parameter = new LithoFilterParameters(
                    context, identifier, pathBuilder, null, RENDER_NEXT_READER, element);
            if (SharedYouTubeSettings.DEBUG_LITHO.get() != LithoLogging.DISABLED) {
                Logger.printDebug(() -> "Searching RenderNext element " + parameter);
            }

            final boolean globalMatched = identifierSearchTree.matches(identifier, parameter)
                    || pathSearchTree.matches(pathBuilder, parameter);
            final boolean watchPageMatched = !globalMatched && isWatchPageActive
                    && (watchPageIdentifierSearchTree.matches(identifier, parameter)
                    || watchPagePathSearchTree.matches(pathBuilder, parameter));

            if (globalMatched || watchPageMatched) {
                if (requiresRenderNext(element)) {
                    if (ElementHostsPatch.isUnknownValueRead(context)
                            || !ElementProtoParserPatch.hideCheckedElement(element)) {
                        Logger.printDebug(() -> "Not hiding element styled with CSS: " + identifier);
                        return element;
                    }
                    Logger.printDebug(() -> "Removing filtered element styled with CSS: " + identifier);
                    return EMPTY_BYTE_ARRAY;
                }

                Logger.printDebug(() -> "Drawing filtered element with Litho: " + identifier);
                return EMPTY_BYTE_ARRAY;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getRenderNextElement failure", ex);
        }

        return element;
    }

    /**
     * Injection point.
     * Called when an observable list, which can hold the items of a list such as the feed, is created.
     */
    public static void addObservableList(List<?> list) {
        synchronized (observableLists) {
            observableLists.add(list);
        }
    }

    /**
     * Injection point.
     * Called when a section of a list, such as the feed or the related videos, is created.
     */
    public static void addListSection(ListSectionInterface section) {
        synchronized (listSections) {
            listSections.add(section);
        }
    }

    /**
     * Injection point.
     * Called when a section of a list is released, such as when the list is created again.
     * <p>
     * A released section can share the list of its items with the section that replaces it.
     * Removing an item through the released section would not lay out the rows of the new one
     * again, and the rows that are views of the list would throw on the next access.
     */
    public static void removeListSection(ListSectionInterface section) {
        synchronized (listSections) {
            listSections.entries.removeIf(reference -> reference.get() == section);
        }
    }

    /**
     * Injection point.
     * Called when the whole element is hidden.
     * <p>
     * Hiding an element replaces it with an empty component, but the item of the element stays
     * in its list. The grids of the tablet layout, such as the feed or the related videos,
     * then show an empty cell in its place. To prevent this, the item is removed from the list.
     */
    public static void removeFilteredElementListItem(@Nullable ContextInterface contextInterface) {
        try {
            if (contextInterface == null) {
                return;
            }

            List<?> decorators = contextInterface.patch_getCommandEventDataDecorators();
            if (decorators == null) {
                return;
            }

            for (Object decorator : decorators) {
                if (decorator instanceof ListItemDecoratorInterface listItemDecorator) {
                    Object item = listItemDecorator.patch_getListItem();
                    if (item != null) {
                        removeListItem(item);
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "removeFilteredElementListItem failure", ex);
        }
    }

    /**
     * Injection point.
     * Called when the item of an element in a list is created, with the bytes of the element after the element hooks.
     * <p>
     * The element hooks hide some elements by removing all their bytes, such as the YouTube Premium promotions.
     * The item of the element stays in its list, and the grids of the tablet layout, such as the feed, show an empty
     * cell in its place. The Litho filter does not see these elements, so the item is removed here.
     */
    public static void removeHiddenElementListItem(Object item, @Nullable byte[] element) {
        try {
            if (element != null && element.length == 0) {
                removeListItem(item);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "removeHiddenElementListItem failure", ex);
        }
    }

    /**
     * Removes the item from its list, on the main thread after the code that is running now,
     * such as the code that adds the item to its list.
     */
    private static void removeListItem(Object item) {
        filteredListItemMarker.accept(item);
        // The lists can only be changed on the main thread.
        Utils.runOnMainThread(() -> {
            // The sections group their items into the rows of some grids, such as
            // the related videos, and lay the rows out again. Other grids, such as
            // the feed, have a list for each item, which some sections put in the
            // order that fills the rows.
            List<ListSectionInterface> sections = new ArrayList<>();
            synchronized (listSections) {
                Iterator<WeakReference<ListSectionInterface>> iterator = listSections.entries.iterator();
                while (iterator.hasNext()) {
                    ListSectionInterface section = iterator.next().get();
                    if (section == null) {
                        iterator.remove();
                        continue;
                    }
                    sections.add(section);
                }
            }

            // Removing the item notifies the list observers, so it is done outside the lock.
            isRemovingListItem = true;
            try {
                for (ListSectionInterface section : sections) {
                    if (section.patch_removeListItem(item)) {
                        Logger.printDebug(() -> "Removed list item of hidden element: " + item);
                        return;
                    }
                }
            } finally {
                isRemovingListItem = false;
            }

            List<?> itemList = null;
            int itemIndex = -1;
            synchronized (observableLists) {
                Iterator<WeakReference<List<?>>> iterator = observableLists.entries.iterator();
                while (iterator.hasNext()) {
                    List<?> list = iterator.next().get();
                    if (list == null) {
                        iterator.remove();
                        continue;
                    }

                    itemIndex = list.indexOf(item);
                    if (itemIndex >= 0) {
                        itemList = list;
                        break;
                    }
                }
            }

            // Removing the item notifies the list observers, so it is done outside the lock.
            if (itemList != null) {
                isRemovingListItem = true;
                try {
                    itemList.remove(itemIndex);
                } finally {
                    isRemovingListItem = false;
                }
                Logger.printDebug(() -> "Removed list item of hidden element: " + item);
            }
        });
    }

    /**
     * Injection point.
     * Called on the main thread when items are removed from a list, such as the feed or the search results,
     * with the observer that keeps the first position of the list that changed since the list was loaded.
     */
    public static void onListItemsRemoved(Object observer, int position, int count) {
        try {
            if (!isRemovingListItem) {
                return;
            }

            List<int[]> positions = removedListItemPositions.get(observer);
            if (positions == null) {
                positions = new ArrayList<>();
                removedListItemPositions.put(observer, positions);
            }
            positions.add(new int[]{position, count});
        } catch (Exception ex) {
            Logger.printException(() -> "onListItemsRemoved failure", ex);
        }
    }

    /**
     * Injection point.
     * Called on the main thread when all the items of a list are loaded again, such as when the feed is refreshed.
     */
    public static void onListReloaded(Object observer) {
        try {
            removedListItemPositions.remove(observer);
        } catch (Exception ex) {
            Logger.printException(() -> "onListReloaded failure", ex);
        }
    }

    /**
     * Injection point.
     * Called on the main thread when a list is left, such as when a video is opened from the search results.
     * <p>
     * The list restores its scroll position when it is loaded again, but it is loaded again
     * with the items of the filtered elements, which are removed only when their elements are hidden again.
     * The position is moved by the items removed before it, so the list shows the same item again.
     *
     * @return The position in the list with the removed items.
     */
    public static int getScrollPosition(Object observer, int position) {
        try {
            List<int[]> positions = removedListItemPositions.get(observer);
            if (positions == null || position < 0) {
                return position;
            }

            // The items removed later have the positions of the list without the items removed earlier.
            for (int i = positions.size() - 1; i >= 0; i--) {
                int[] removed = positions.get(i);
                if (position >= removed[0]) {
                    position += removed[1];
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getScrollPosition failure", ex);
        }

        return position;
    }

    /**
     * Injection point.
     * Called on the main thread when items are removed from the list of a filtered view, such as the related videos
     * of the watch page in landscape, before the view notifies its observers.
     * <p>
     * The view keeps the positions of its items in the list, and moves back the positions of its items after the
     * removed items only after the notification. The watch page reads the view during the notification,
     * so the positions are moved back here.
     *
     * @param positions The positions of the items of the view in the list, without the removed items.
     * @param start     The index in the view of the first item after the removed items.
     * @param count     The number of items removed from the list.
     */
    public static void moveFilteredViewPositionsBack(ArrayList<Integer> positions, int start, int count) {
        try {
            for (int i = start, size = positions.size(); i < size; i++) {
                positions.set(i, positions.get(i) - count);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "moveFilteredViewPositionsBack failure", ex);
        }
    }

    /**
     * Injection point.
     * Called for each item after an item that is removed from a grid, on the main thread.
     * <p>
     * The item moves back by one position, and can move to another column. The position is changed
     * in the bytes of its element, which the item is laid out with again when the grid lays out its rows again.
     * Otherwise, the item keeps the spacing of its old column, such as a Short of the left column
     * with the spacing of the right column.
     */
    public static void moveGridItemBack(@Nullable byte[] element) {
        if (element == null) {
            return;
        }
        try {
            int start = 0;
            int end = element.length;
            for (int depth = 0; depth < GRID_ITEM_POSITION_PATH.length; depth++) {
                final int field = GRID_ITEM_POSITION_PATH[depth];
                final boolean isPosition = depth == GRID_ITEM_POSITION_PATH.length - 1;
                CodedInputStream input = CodedInputStream.newInstance(element, start, end - start);
                int messageStart = -1;
                while (!input.isAtEnd()) {
                    final int tag = input.readTag();
                    final int wireType = WireFormat.getTagWireType(tag);
                    if (WireFormat.getTagFieldNumber(tag) != field) {
                        input.skipField(tag);
                    } else if (isPosition && wireType == WireFormat.WIRETYPE_VARINT) {
                        final int positionStart = start + input.getTotalBytesRead();
                        final long position = input.readRawVarint64();
                        // Positions start at 0. A position of one byte stays one byte, so it's changed in place.
                        if (position > 0 && start + input.getTotalBytesRead() == positionStart + 1) {
                            element[positionStart] = (byte) (position - 1);
                            Logger.printDebug(() -> "Moved grid item back to position: " + (position - 1));
                        }
                        return;
                    } else if (!isPosition && wireType == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                        final int length = input.readRawVarint32();
                        messageStart = start + input.getTotalBytesRead();
                        end = messageStart + length;
                        break;
                    } else {
                        input.skipField(tag);
                    }
                }
                if (messageStart < 0) {
                    return;
                }
                start = messageStart;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "moveGridItemBack failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static int getExecutorCorePoolSize(int originalCorePoolSize) {
        if (originalCorePoolSize != LITHO_LAYOUT_THREAD_POOL_SIZE) {
            Logger.printDebug(() -> "Overriding core thread pool size from: " + originalCorePoolSize
                    + " to: " + LITHO_LAYOUT_THREAD_POOL_SIZE);
        }

        return LITHO_LAYOUT_THREAD_POOL_SIZE;
    }

    /**
     * Injection point.
     */
    public static int getExecutorMaxThreads(int originalMaxThreads) {
        if (originalMaxThreads != LITHO_LAYOUT_THREAD_POOL_SIZE) {
            Logger.printDebug(() -> "Overriding max thread pool size from: " + originalMaxThreads
                    + " to: " + LITHO_LAYOUT_THREAD_POOL_SIZE);
        }

        return LITHO_LAYOUT_THREAD_POOL_SIZE;
    }
}
