/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.ui.Dim.dp;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.videoplayer.ShortsDownloadButton;

/**
 * Adds buttons to the Shorts player: the clear screen of the Shorts player menu, and a download button.
 * <p>
 * The buttons are views on top of the overlay of the Short, placed below the menu button at the top right
 * of the Shorts header once the menu button is visible.
 * <p>
 * Also hides the labels of the action buttons, other than the like and comment counts.
 * Without labels, the action buttons are moved closer together.
 */
@SuppressWarnings("unused")
public final class ShortsActionButtonsPatch {

    private static final String CLEAR_SCREEN_ICON = "morphe_shorts_clear_screen";

    private static final int ICON_SIZE = dp(28);
    private static final int MIN_CELL_WIDTH = dp(48);
    private static final int CELL_PADDING = dp(6);
    private static final int EDGE_MARGIN = dp(6);
    private static final int LABEL_TOP_MARGIN = dp(2);
    private static final int LABEL_TEXT_SIZE_SP = 12;
    private static final int LABEL_SHADOW_RADIUS = dp(2);
    private static final int LABEL_SHADOW_DY = dp(1);
    private static final int LABEL_SHADOW_COLOR = 0x80000000;
    /** Distance between the tops of the action buttons without labels. */
    private static final int LABELLESS_PITCH = dp(50);

    /** An action button ends this close to the right side of the overlay. */
    private static final int ACTION_BUTTON_END = dp(48);
    private static final int MAX_ACTION_BUTTON_WIDTH = dp(110);
    private static final int MIN_ACTION_BUTTON_HEIGHT = dp(28);
    private static final int MAX_ACTION_BUTTON_HEIGHT = dp(140);
    /** The action buttons are in the lower part of the Short. */
    private static final float ACTION_BUTTONS_MIN_TOP_FRACTION = 0.25f;
    /** Like, dislike, comment, share, remix and sound: other views at the right side are fewer. */
    private static final int MIN_ACTION_BUTTONS = 3;

    private static final long SCAN_INTERVAL_MILLISECONDS = 250;

    /** The menu button of the Shorts header is at the top right of the window. */
    private static final float HEADER_MAX_TOP_FRACTION = 0.2f;
    private static final int HEADER_BUTTON_END = dp(40);
    private static final int MIN_HEADER_BUTTON_SIZE = dp(24);
    private static final int MAX_HEADER_BUTTON_SIZE = dp(80);
    /** Rows below the header, such as the feed filter chips shown while paused. */
    private static final float MIN_HEADER_ROW_WIDTH_FRACTION = 0.6f;
    private static final int MAX_HEADER_ROW_HEIGHT = dp(80);
    /** A row below the header can start this far above the bottom of the menu button. */
    private static final int HEADER_ROW_OVERLAP = dp(8);
    private static final int MAX_HEADER_ROW_GAP = dp(72);
    private static final int HEADER_GAP = dp(4);

    /** Views with an alpha this low are not visible. */
    private static final float MIN_VISIBLE_ALPHA = 0.01f;

    private static final int OVERLAY_CONTAINER_ID = ResourceUtils.getIdIdentifier("reel_player_overlay_container");

    private static final boolean HIDE_LABELS = Settings.HIDE_SHORTS_ACTION_BUTTON_LABELS.get();

    /** Tag of the views of this patch, which are not buttons or rows of the app. */
    private static final Object OWN_VIEW_TAG = new Object();

    // A neighboring Short may start playback before the visible one leaves the screen.
    private static final Map<View, Runnable> clearScreenActions = new WeakHashMap<>();

    /** Roots of the Shorts fragments with a listener. */
    private static final Map<View, Boolean> roots = new WeakHashMap<>();

    private ShortsActionButtonsPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isClearScreenIncluded() {
        return false; // Modified during patching.
    }

    private static boolean showClearScreenButton() {
        return isClearScreenIncluded() && Settings.SHORTS_CLEAR_SCREEN_BUTTON.get();
    }

    private static boolean showDownloadButton() {
        return Settings.SHORTS_DOWNLOAD_ACTION_BUTTON.get() && Settings.SHORTS_DOWNLOAD_ACTION_BUTTON.isAvailable();
    }

    /**
     * Injection point.
     * <p>
     * Called when a Litho text is created. Hides the labels of the Shorts action buttons.
     * The like and comment counts are kept.
     */
    public static CharSequence onLithoTextLoaded(ContextInterface contextInterface, CharSequence text) {
        try {
            if (!HIDE_LABELS || text == null || text.length() == 0) {
                return text;
            }
            StringBuilder path = contextInterface.patch_getPathBuilder();
            if (!Utils.contains(path, "shorts_action_bar.e") && !Utils.contains(path, "reel_action_bar.e")) {
                return text;
            }
            for (int i = 0, length = text.length(); i < length; i++) {
                if (Character.isDigit(text.charAt(i))) {
                    return text;
                }
            }
            return "";
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
        }
        return text;
    }

    public static void bindClearScreen(View root, Runnable action) {
        clearScreenActions.put(root, action);
    }

    /**
     * Injection point. Called when the view of the Shorts fragment is created.
     */
    public static void onShortsViewCreated(View view) {
        try {
            if (!(view instanceof ViewGroup root) || roots.containsKey(root)) {
                return;
            }
            final boolean showButtons = showClearScreenButton() || showDownloadButton();
            if (!showButtons && !HIDE_LABELS) {
                return;
            }

            roots.put(root, Boolean.TRUE);
            Tracker tracker = new Tracker(root, showButtons);
            root.addOnAttachStateChangeListener(tracker);
            if (root.isAttachedToWindow()) tracker.onViewAttachedToWindow(root);
        } catch (Exception ex) {
            Logger.printException(() -> "onShortsViewCreated failure", ex);
        }
    }

    /** The tree observer belongs to the window, so unregister when leaving Shorts. */
    private static final class Tracker implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnPreDrawListener {
        private final ViewGroup root;
        private final Header header;
        private final List<Column> columns = new ArrayList<>();
        private final List<ViewGroup> overlays = new ArrayList<>();
        private boolean dirty;
        private long nextScan;

        Tracker(ViewGroup root, boolean showButtons) {
            this.root = root;
            header = showButtons ? new Header() : null;
        }

        @Override public void onViewAttachedToWindow(View view) {
            dirty = true;
            nextScan = 0;
            ViewTreeObserver observer = root.getViewTreeObserver();
            observer.addOnGlobalLayoutListener(this);
            observer.addOnPreDrawListener(this);
        }

        @Override public void onViewDetachedFromWindow(View view) {
            ViewTreeObserver observer = root.getViewTreeObserver();
            if (observer.isAlive()) {
                observer.removeOnGlobalLayoutListener(this);
                observer.removeOnPreDrawListener(this);
            }
        }

        @Override public void onGlobalLayout() {
            if (dirty) return;
            dirty = true;
            long delay = nextScan - SystemClock.uptimeMillis();
            if (delay > 0) root.postInvalidateDelayed(delay);
        }

        @Override public boolean onPreDraw() {
            if (!root.isAttachedToWindow() || !root.isShown()) return true;
            try {
                // Translation and alpha can change without a layout pass. Only read cached
                // views on those frames, and coalesce bursts of layout changes during paging.
                boolean scan = dirty && SystemClock.uptimeMillis() >= nextScan;
                if (scan) {
                    dirty = false;
                    nextScan = SystemClock.uptimeMillis() + SCAN_INTERVAL_MILLISECONDS;
                    refreshColumns();
                    if (header != null && !columns.isEmpty()) header.findHeader(root.getRootView());
                }
                if (header != null && !columns.isEmpty()) header.updatePosition(root.getRootView());
                for (int i = 0; i < columns.size(); i++) columns.get(i).update(scan);
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
            return true;
        }

        private void refreshColumns() {
            overlays.clear();
            findOverlays(root, overlays);
            for (int i = columns.size() - 1; i >= 0; i--) {
                Column column = columns.get(i);
                ViewGroup overlay = column.overlayRef.get();
                if (!overlays.remove(overlay)) {
                    columns.remove(i);
                    column.restore();
                    if (overlay != null) {
                        column.restoreOverlay(overlay);
                        if (column.layout != null) overlay.removeView(column.layout);
                    }
                }
            }
            for (int i = 0; i < overlays.size(); i++) columns.add(new Column(overlays.get(i), header));
            overlays.clear();
        }
    }

    private static void findOverlays(ViewGroup group, List<ViewGroup> overlays) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getId() == OVERLAY_CONTAINER_ID && child instanceof FrameLayout overlay) {
                overlays.add(overlay);
            } else if (child instanceof ViewGroup childGroup) {
                findOverlays(childGroup, overlays);
            }
        }
    }

    private static final class Header {
        private WeakReference<View> headerButtonRef = new WeakReference<>(null);
        private final List<WeakReference<View>> headerRowRefs = new ArrayList<>();
        private final int[] location = new int[2];
        private boolean visible;
        private float centerX;
        private int bottom;

        // All pages in the pager share the same window coordinates for the header.
        private void updatePosition(View window) {
            View button = headerButtonRef.get();
            if (button == null || button.getRootView() != window || !isDrawn(button)) {
                visible = false;
                return;
            }
            button.getLocationInWindow(location);
            centerX = location[0] + button.getWidth() / 2f;
            bottom = location[1] + button.getHeight();
            for (int i = 0; i < headerRowRefs.size(); i++) {
                View row = headerRowRefs.get(i).get();
                if (row != null && isDrawn(row)) {
                    row.getLocationInWindow(location);
                    bottom = Math.max(bottom, location[1] + row.getHeight());
                }
            }
            visible = true;
        }

        /**
         * Finds the menu button at the top right of the Shorts header, and the rows right below the header.
         */
        private void findHeader(View window) {
            final int width = window.getWidth();
            final int height = window.getHeight();
            if (width <= 0 || height <= 0 || !(window instanceof ViewGroup group)) {
                return;
            }
            View[] button = new View[1];
            int[] buttonBounds = new int[4];
            findHeaderButton(group, 0, 0, width, height, button, buttonBounds);
            headerButtonRef = new WeakReference<>(button[0]);

            headerRowRefs.clear();
            if (button[0] != null) {
                final int buttonBottom = buttonBounds[1] + buttonBounds[3];
                List<View> rows = new ArrayList<>();
                findHeaderRows(group, 0, 0, Math.round(width * MIN_HEADER_ROW_WIDTH_FRACTION),
                        buttonBottom - HEADER_ROW_OVERLAP, buttonBottom + MAX_HEADER_ROW_GAP, rows);
                for (View row : rows) {
                    headerRowRefs.add(new WeakReference<>(row));
                }
            }
        }
    }

    private static void findHeaderButton(ViewGroup group, int offsetX, int offsetY, int width, int height,
                                         View[] button, int[] buttonBounds) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getTag() == OWN_VIEW_TAG) {
                continue;
            }
            final int left = offsetX + child.getLeft() + Math.round(child.getTranslationX());
            final int top = offsetY + child.getTop() + Math.round(child.getTranslationY());
            final int childWidth = child.getWidth();
            final int childHeight = child.getHeight();
            if (top > height * HEADER_MAX_TOP_FRACTION || left >= width || top + childHeight <= 0) {
                continue;
            }

            if (top >= 0 && isSizeInRange(childWidth, MIN_HEADER_BUTTON_SIZE, MAX_HEADER_BUTTON_SIZE)
                    && isSizeInRange(childHeight, MIN_HEADER_BUTTON_SIZE, MAX_HEADER_BUTTON_SIZE)
                    && Math.abs(left + childWidth - width) <= HEADER_BUTTON_END
                    && isButton(child)) {
                // The topmost, then the rightmost.
                if (button[0] == null || top < buttonBounds[1]
                        || (top == buttonBounds[1] && left > buttonBounds[0])) {
                    button[0] = child;
                    buttonBounds[0] = left;
                    buttonBounds[1] = top;
                    buttonBounds[2] = childWidth;
                    buttonBounds[3] = childHeight;
                }
                // Views inside a button are part of it.
                continue;
            }
            if (child instanceof ViewGroup childGroup) {
                findHeaderButton(childGroup, left - child.getScrollX(), top - child.getScrollY(),
                        width, height, button, buttonBounds);
            }
        }
    }

    private static void findHeaderRows(ViewGroup group, int offsetX, int offsetY, int minWidth,
                                       int minTop, int maxTop, List<View> rows) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getTag() == OWN_VIEW_TAG) {
                continue;
            }
            final int left = offsetX + child.getLeft() + Math.round(child.getTranslationX());
            final int top = offsetY + child.getTop() + Math.round(child.getTranslationY());
            final int childWidth = child.getWidth();
            final int childHeight = child.getHeight();
            if (top > maxTop) {
                continue;
            }
            if (top >= minTop && childWidth >= minWidth && childHeight > 0 && childHeight <= MAX_HEADER_ROW_HEIGHT) {
                rows.add(child);
                continue;
            }
            if (child instanceof ViewGroup childGroup) {
                findHeaderRows(childGroup, left - child.getScrollX(), top - child.getScrollY(),
                        minWidth, minTop, maxTop, rows);
            }
        }
    }

    private static boolean isSizeInRange(int size, int min, int max) {
        return size >= min && size <= max;
    }

    private static boolean isButton(View view) {
        return view.isClickable() || Utils.isNotEmpty(view.getContentDescription());
    }

    @Nullable
    private static View getParentView(View view) {
        return view.getParent() instanceof View parent ? parent : null;
    }

    /**
     * @return If the view is drawn in its window.
     */
    private static boolean isDrawn(View view) {
        if (!view.isAttachedToWindow() || !view.isShown()) {
            return false;
        }
        for (View current = view; current != null; current = getParentView(current)) {
            if (current.getAlpha() <= MIN_VISIBLE_ALPHA) {
                return false;
            }
        }
        return true;
    }

    private static void enterClearScreen(View button) {
        for (View view = button; view != null; view = getParentView(view)) {
            Runnable action = clearScreenActions.get(view);
            if (action != null) {
                try {
                    action.run();
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not enter Shorts clear screen", ex);
                }
                return;
            }
        }
        Logger.printDebug(() -> "No watch fragment for this Shorts overlay");
    }

    private static void download() {
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) {
            Logger.printDebug(() -> "No video id to download");
            return;
        }
        DownloadsPatch.downloadVideoWithoutAppButton(videoId);
    }

    private static final class Column {
        private final WeakReference<ViewGroup> overlayRef;
        /** The added buttons, or null if no button is shown. */
        @Nullable
        private final LinearLayout layout;

        // Only the last button's visibility is needed between layout passes.
        private WeakReference<View> soundButton = new WeakReference<>(null);
        private final Header header;
        private final int[] overlayLocation = new int[2];

        /**
         * Children of the parent of the action buttons with the buttons above the sound button,
         * from top to bottom. Without labels, they are moved down closer together.
         */
        private List<WeakReference<View>> cellRefs = new ArrayList<>();
        /** Tops of the cells and of the sound button in the overlay, as laid out by the app. */
        private int[] cellTops = new int[0];
        private int soundTop;
        /** Translations of the moved cells before they were moved, and the translations they were given. */
        private final Map<View, float[]> shifts = new WeakHashMap<>();

        Column(ViewGroup overlay, Header header) {
            this.header = header;
            overlayRef = new WeakReference<>(overlay);
            layout = createLayout(overlay.getContext());
            if (layout != null) {
                overlay.addView(layout, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP | Gravity.LEFT
                ));
            }
        }

        private void clearScreen(View button) {
            ViewGroup overlay = overlayRef.get();
            if (overlay == null) return;
            String videoId = VideoInformation.getVideoId();
            enterClearScreen(button);
            // Some player configurations accept the native state without hiding the controls.
            button.postDelayed(() -> {
                if (!isDrawn(button) || !videoId.equals(VideoInformation.getVideoId())
                        || !isDescendant(overlay, button)) return;
                List<View> buttons = findActionButtons(overlay);
                if (buttons.size() >= MIN_ACTION_BUTTONS && isDrawn(buttons.get(0))) {
                    hideOverlayUntilTap(overlay, videoId);
                }
            }, 500);
        }

        private String clearedVideoId;
        private float previousAlpha;
        private View restoreTarget;

        private void hideOverlayUntilTap(ViewGroup overlay, String videoId) {
            if (restoreTarget != null) return;
            // The video surface is outside reel_player_overlay_container. Keep the
            // container touchable so a tap restores it and the pager can still intercept swipes.
            View target = new View(overlay.getContext());
            target.setTag(OWN_VIEW_TAG);
            target.setOnClickListener(v -> restoreOverlay(overlay));
            target.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {}

                @Override public void onViewDetachedFromWindow(View v) {
                    if (restoreTarget == v) {
                        restoreOverlayAlpha(overlay);
                        overlay.post(() -> overlay.removeView(v));
                    }
                }
            });
            restoreTarget = target;
            clearedVideoId = videoId;
            previousAlpha = overlay.getAlpha();
            overlay.addView(target, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            overlay.setAlpha(0f);
        }

        private void restoreOverlayAlpha(ViewGroup overlay) {
            restoreTarget = null;
            if (overlay.getAlpha() == 0f) overlay.setAlpha(previousAlpha);
        }

        private void restoreOverlay(ViewGroup overlay) {
            View target = restoreTarget;
            if (target == null) return;
            restoreOverlayAlpha(overlay);
            overlay.removeView(target);
        }

        @Nullable
        private LinearLayout createLayout(Context context) {
            LinearLayout layout = new LinearLayout(context);
            layout.setOrientation(LinearLayout.VERTICAL);
            layout.setGravity(Gravity.CENTER_HORIZONTAL);
            layout.setVisibility(View.INVISIBLE);
            layout.setTag(OWN_VIEW_TAG);

            if (showClearScreenButton()) {
                layout.addView(createCell(context, CLEAR_SCREEN_ICON,
                        str("morphe_shorts_clear_screen_button_label"),
                        this::clearScreen));
            }
            if (showDownloadButton()) {
                layout.addView(createCell(context, ShortsDownloadButton.DOWNLOAD_ICON,
                        str("morphe_download"),
                        v -> download()));
            }
            return layout.getChildCount() == 0 ? null : layout;
        }

        private static View createCell(Context context, String iconName, String label, View.OnClickListener onClick) {
            LinearLayout cell = new LinearLayout(context);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setMinimumWidth(MIN_CELL_WIDTH);
            cell.setPadding(0, CELL_PADDING, 0, HIDE_LABELS ? 0 : CELL_PADDING);
            if (HIDE_LABELS) {
                // The same distance as between the action buttons without labels.
                cell.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, LABELLESS_PITCH));
            }
            cell.setContentDescription(label);
            cell.setOnClickListener(onClick);

            TypedValue background = new TypedValue();
            if (context.getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless, background, true)) {
                cell.setBackgroundResource(background.resourceId);
            }

            ImageView icon = new ImageView(context);
            Drawable drawable = ResourceUtils.getDrawable(iconName);
            if (drawable != null) {
                drawable = drawable.mutate();
                drawable.setTint(Color.WHITE);
                icon.setImageDrawable(drawable);
            }
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            cell.addView(icon, new LinearLayout.LayoutParams(ICON_SIZE, ICON_SIZE));

            if (HIDE_LABELS) {
                return cell;
            }

            TextView text = new TextView(context);
            text.setText(label);
            text.setTextColor(Color.WHITE);
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, LABEL_TEXT_SIZE_SP);
            text.setSingleLine(true);
            text.setGravity(Gravity.CENTER_HORIZONTAL);
            text.setShadowLayer(LABEL_SHADOW_RADIUS, 0, LABEL_SHADOW_DY, LABEL_SHADOW_COLOR);
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            textParams.topMargin = LABEL_TOP_MARGIN;
            cell.addView(text, textParams);
            return cell;
        }

        void update(boolean scan) {
            ViewGroup overlay = overlayRef.get();
            if (overlay == null || !overlay.isAttachedToWindow()) {
                return;
            }

            if (restoreTarget != null) {
                if (overlay.getAlpha() == 0f && clearedVideoId.equals(VideoInformation.getVideoId())) return;
                restoreOverlay(overlay);
            }

            if (scan) {
                restore();
                List<View> buttons = findActionButtons(overlay);
                soundButton = new WeakReference<>(buttons.isEmpty() ? null : buttons.get(buttons.size() - 1));
                if (HIDE_LABELS) findCells(overlay, buttons);
            }

            View sound = soundButton.get();
            final float alpha = sound == null ? 0 : getVisibleAlpha(overlay, sound);
            if (alpha <= MIN_VISIBLE_ALPHA) {
                if (layout != null && layout.getVisibility() != View.INVISIBLE) {
                    layout.setVisibility(View.INVISIBLE);
                }
                restore();
                return;
            }

            // Without labels, the buttons are moved down to the sound button, the same distance apart.
            // Moving them down keeps them inside the bounds of their parent, which cuts off what is above it.
            final int cellCount = cellRefs.size();
            for (int i = 0; i < cellCount; i++) {
                View cell = cellRefs.get(i).get();
                if (cell == null) {
                    continue;
                }
                final int targetTop = soundTop - (cellCount - i) * LABELLESS_PITCH;
                final int move = Math.max(0, targetTop - cellTops[i]);
                shift(cell, move);
            }

            if (layout == null) {
                return;
            }
            // Keep measuring while hidden. A swiping page must never borrow the action
            // bar's coordinates while waiting for the fixed header to enter its bounds.
            if (!positionBelowHeader(overlay, layout)) {
                if (layout.getVisibility() != View.INVISIBLE) layout.setVisibility(View.INVISIBLE);
                return;
            }
            if ((scan || layout.getVisibility() != View.VISIBLE)
                    && overlay.indexOfChild(layout) != overlay.getChildCount() - 1) {
                layout.bringToFront();
            }
            if (layout.getAlpha() != alpha) layout.setAlpha(alpha);
            if (layout.getVisibility() != View.VISIBLE) layout.setVisibility(View.VISIBLE);
        }

        private boolean positionBelowHeader(ViewGroup overlay, View layout) {
            if (header == null || layout.getWidth() <= 0 || layout.getHeight() <= 0) return false;
            if (!header.visible) return false;
            overlay.getLocationInWindow(overlayLocation);
            final float y = header.bottom + HEADER_GAP - overlayLocation[1];
            if (y < 0 || y + layout.getHeight() > overlay.getHeight()) return false;
            float x = header.centerX - overlayLocation[0] - layout.getWidth() / 2f;
            // A label can extend past the edge when centered under the header menu.
            x = Math.max(0, Math.min(x, overlay.getWidth() - layout.getWidth() - EDGE_MARGIN));
            if (layout.getX() != x) {
                layout.setX(x);
            }
            if (layout.getY() != y) {
                layout.setY(y);
            }
            return true;
        }

        /**
         * Finds the children of the parent of all action buttons that hold the buttons above the sound button.
         * Without them, the buttons are not moved.
         */
        private void findCells(ViewGroup overlay, List<View> buttons) {
            cellRefs = new ArrayList<>();
            cellTops = new int[0];
            final int count = buttons.size();
            if (count < MIN_ACTION_BUTTONS) {
                return;
            }

            View topButton = buttons.get(0);
            // Ancestors of the first button, from the button up to the overlay.
            List<View> chain = new ArrayList<>();
            for (View current = topButton; current != null && current != overlay; current = getParentView(current)) {
                chain.add(current);
            }
            int commonIndex = 0;
            for (int i = 1; i < count; i++) {
                View ancestor = buttons.get(i);
                while (ancestor != null && !chain.contains(ancestor)) {
                    View parent = getParentView(ancestor);
                    ancestor = parent != overlay ? parent : null;
                }
                if (ancestor == null) {
                    return;
                }
                commonIndex = Math.max(commonIndex, chain.indexOf(ancestor));
            }
            View container = chain.get(commonIndex);
            if (buttons.contains(container)) {
                return;
            }

            List<View> cells = new ArrayList<>(count);
            for (View button : buttons) {
                View cell = button;
                while (cell != null && cell.getParent() != container) {
                    cell = getParentView(cell);
                }
                if (cell == null || cells.contains(cell)) {
                    // Two buttons in one child cannot be moved apart.
                    return;
                }
                cells.add(cell);
            }

            soundTop = getTopInOverlay(overlay, cells.get(count - 1));
            int[] tops = new int[count - 1];
            List<WeakReference<View>> refs = new ArrayList<>(count - 1);
            for (int i = 0; i < count - 1; i++) {
                View cell = cells.get(i);
                tops[i] = getTopInOverlay(overlay, cell);
                refs.add(new WeakReference<>(cell));
            }
            cellTops = tops;
            cellRefs = refs;
        }

        private void shift(View cell, float move) {
            final float translation = cell.getTranslationY();
            float[] shift = shifts.get(cell);
            if (shift == null) {
                shift = new float[]{translation, Float.NaN};
                shifts.put(cell, shift);
            } else if (translation != shift[1]) {
                // The app changed the translation.
                shift[0] = translation;
            }
            final float target = shift[0] + move;
            if (translation != target) {
                cell.setTranslationY(target);
            }
            shift[1] = target;
        }

        /**
         * Puts the action buttons back where the app placed them.
         */
        private void restore() {
            if (shifts.isEmpty()) {
                return;
            }
            for (Map.Entry<View, float[]> entry : shifts.entrySet()) {
                View cell = entry.getKey();
                float[] shift = entry.getValue();
                if (cell.getTranslationY() == shift[1]) {
                    cell.setTranslationY(shift[0]);
                }
            }
            shifts.clear();
        }

        /**
         * @return The action buttons from top to bottom, or an empty list if they are not found.
         */
        private List<View> findActionButtons(ViewGroup overlay) {
            List<View> buttons = new ArrayList<>();
            final int overlayWidth = overlay.getWidth();
            final int overlayHeight = overlay.getHeight();
            if (overlayWidth <= 0 || overlayHeight <= 0) {
                return buttons;
            }
            collectActionButtons(overlay, 0, 0, overlayWidth, overlayHeight, buttons);
            if (buttons.size() < MIN_ACTION_BUTTONS) {
                buttons.clear();
                return buttons;
            }
            buttons.sort(Comparator.comparingInt(button -> getTopInOverlay(overlay, button)));
            return buttons;
        }

        private void collectActionButtons(ViewGroup group, int offsetX, int offsetY,
                                          int overlayWidth, int overlayHeight, List<View> buttons) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child == layout || child.getVisibility() != View.VISIBLE) {
                    continue;
                }
                final int left = offsetX + child.getLeft() + Math.round(child.getTranslationX());
                final int top = offsetY + child.getTop() + Math.round(child.getTranslationY());

                if (isActionButton(child, left, top, overlayWidth, overlayHeight)) {
                    buttons.add(child);
                    // Views inside a button are part of it.
                    continue;
                }
                if (child instanceof ViewGroup childGroup) {
                    collectActionButtons(childGroup,
                            left - child.getScrollX(), top - child.getScrollY(),
                            overlayWidth, overlayHeight, buttons);
                }
            }
        }

        private static boolean isActionButton(View view, int left, int top, int overlayWidth, int overlayHeight) {
            final int width = view.getWidth();
            final int height = view.getHeight();
            return width > 0 && width <= MAX_ACTION_BUTTON_WIDTH
                    && isSizeInRange(height, MIN_ACTION_BUTTON_HEIGHT, MAX_ACTION_BUTTON_HEIGHT)
                    && left + width >= overlayWidth - ACTION_BUTTON_END && left >= overlayWidth / 2
                    && top >= overlayHeight * ACTION_BUTTONS_MIN_TOP_FRACTION && top + height <= overlayHeight
                    && isButton(view);
        }

        private static boolean isDescendant(View overlay, View view) {
            for (View parent = getParentView(view); parent != null; parent = getParentView(parent)) {
                if (parent == overlay) {
                    return true;
                }
            }
            return false;
        }

        /**
         * @return The alpha the view is drawn with in the overlay, or 0 if it is not drawn.
         */
        private static float getVisibleAlpha(ViewGroup overlay, View view) {
            float alpha = 1;
            View current = view;
            while (current != null && current != overlay) {
                if (current.getVisibility() != View.VISIBLE) {
                    return 0;
                }
                alpha *= current.getAlpha();
                current = getParentView(current);
            }
            return current == overlay ? alpha : 0;
        }

        private static int getTopInOverlay(ViewGroup overlay, View view) {
            float y = 0;
            View current = view;
            while (current != null && current != overlay) {
                y += current.getTop() + current.getTranslationY();
                View parent = getParentView(current);
                if (parent != null) {
                    y -= parent.getScrollY();
                }
                current = parent;
            }
            return Math.round(y);
        }
    }
}

