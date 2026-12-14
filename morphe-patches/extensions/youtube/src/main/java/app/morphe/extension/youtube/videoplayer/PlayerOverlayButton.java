/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.animation.ValueAnimator;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Animatable2;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.ToggleButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.HidePlayerOverlayButtonsPatch;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class PlayerOverlayButton {

    public interface PlayerOverlayButtonIsEnabledInterface {
        boolean isButtonCurrentlyEnabled();
    }

    public static final int BUTTON_WIDTH = (int) ResourceUtils.getDimension(
            "controls_overlay_action_button_size");

    /**
     * The app's own player icons carry a soft drop shadow, which is what keeps a white icon
     * readable over bright video once the circle behind it is made transparent.
     */
    private static final class ShadowedIconDrawable extends DrawableWrapper {
        private static final int SHADOW_FADE_IN_DURATION = 200;

        @Nullable
        private Bitmap shadow;
        private final Paint shadowPaint = new Paint();
        @Nullable
        private ValueAnimator shadowFade;

        ShadowedIconDrawable(Drawable icon) {
            super(icon);
            // The shadow is left out while the icon animates, so it has to come back at the end.
            if (icon instanceof Animatable2 animated) {
                animated.registerAnimationCallback(new Animatable2.AnimationCallback() {
                    @Override
                    public void onAnimationEnd(Drawable drawable) {
                        fadeInShadow();
                    }
                });
            }
        }

        // Showing the whole shadow in one frame reads as a flicker.
        private void fadeInShadow() {
            if (shadowFade != null) {
                shadowFade.cancel();
            }
            shadowFade = ValueAnimator.ofInt(0, 255);
            shadowFade.setDuration(SHADOW_FADE_IN_DURATION);
            shadowFade.addUpdateListener(animation -> {
                shadowPaint.setAlpha((int) animation.getAnimatedValue());
                invalidateSelf();
            });
            shadowFade.start();
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            super.onBoundsChange(bounds);
            shadow = null;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            // The shadow is a still image, so it would lag behind a rotating or scaling icon.
            final boolean animating = getDrawable() instanceof Animatable animated && animated.isRunning();
            if (!animating) {
                if (shadow == null) {
                    buildShadow();
                }
                if (shadow != null) {
                    Rect bounds = getBounds();
                    canvas.drawBitmap(shadow, bounds.left, bounds.top, shadowPaint);
                }
            }

            super.draw(canvas);
        }

        private void buildShadow() {
            Drawable icon = getDrawable();
            Rect bounds = getBounds();
            if (icon == null || bounds.isEmpty()) return;

            shadow = IconShadow.build(icon, bounds.width(), bounds.height());
        }
    }

    /**
     * Wraps the current icon so it keeps the shadow after a button swaps its own drawable,
     * which the mute and video scale buttons do when their state changes.
     */
    private static void applyIconShadow(View button) {
        if (!IconShadow.isAvailable() || !(button instanceof ImageView imageView)) return;

        Drawable icon = imageView.getDrawable();
        if (icon != null && !(icon instanceof ShadowedIconDrawable)) {
            imageView.setImageDrawable(new ShadowedIconDrawable(icon));
        }
    }

    private static boolean skipFirstExceptionLog = true;

    /**
     * Maximum number of pre-draw passes skipped between two searches of a container
     * that cannot be found. At the display refresh rate this keeps the worst case
     * delay of finding a newly appearing container in the range of a few frames.
     */
    private static final int SEARCH_BACKOFF_MAX_INTERVAL = 16;

    /**
     * Tracks a single container view whose end margin must be kept clear of overlay buttons.
     * <p>
     * Call {@link #updateContainerRef} once when a button is first added to locate the view, then call
     * {@link #updateMargin} on every pre-draw pass to keep the margin in sync with the
     * current button count and width.
     */
    private static class MarginAdjustableContainer {
        private static final int CHAPTER_TITLE_ID = ResourceUtils.getIdentifier(
                ResourceType.ID, "time_bar_chapter_title");
        private final String resourceName;
        /**
         * Resolved identifier of {@link #resourceName}. Resource ids do not change while the
         * process runs, and resolving them by name scans the whole resource table, which is
         * far too slow to do on every pre-draw pass while the container cannot be found
         * (such as while the home feed scrolls with the player still alive).
         */
        private int resolvedId;
        private boolean idResolved;
        private WeakReference<View> containerRef = new WeakReference<>(null);
        private int lastMarginEnd = -1;
        /**
         * Consecutive failed searches of the container. Each failure doubles the number of
         * pre-draw passes skipped before the next search, up to
         * {@link #SEARCH_BACKOFF_MAX_INTERVAL} passes.
         */
        private int failedSearches;
        private int skippedSearches;
        /**
         * Root view of the last search. A different root means the layout context changed,
         * and the next search runs immediately instead of waiting out the backoff.
         */
        private WeakReference<View> lastSearchRootRef = new WeakReference<>(null);

        MarginAdjustableContainer(String resourceName) {
            this.resourceName = resourceName;
        }

        /**
         * Walks up the view hierarchy from {@code sourceButtonViewGroup} to find the
         * target view by resource name. No-op if already resolved or the ID is missing.
         * <p>
         * While the container cannot be found, such as during background playback or with
         * the miniplayer over the home feed, the walk visits the whole window hierarchy and
         * is not repeated on every pre-draw pass but with a bounded backoff that resets as
         * soon as the layout context changes.
         */
        void updateContainerRef(View sourceButtonView) {
            View currentContainerView = containerRef.get();
            if (currentContainerView != null && currentContainerView.isAttachedToWindow()) {
                return;
            }

            if (currentContainerView != null) {
                // The container was found before but is no longer attached. The next search
                // must run, and the margin must be applied again when a new one appears.
                containerRef.clear();
                lastMarginEnd = -1;
                failedSearches = 0;
                skippedSearches = 0;
            }

            final View searchRoot = sourceButtonView.getRootView();
            if (lastSearchRootRef.get() != searchRoot) {
                lastSearchRootRef = new WeakReference<>(searchRoot);
                failedSearches = 0;
                skippedSearches = 0;
            }

            if (failedSearches > 0
                    && ++skippedSearches < Math.min(1 << failedSearches, SEARCH_BACKOFF_MAX_INTERVAL)) {
                return;
            }
            skippedSearches = 0;

            if (!idResolved) {
                idResolved = true;
                resolvedId = ResourceUtils.getIdentifier(ResourceType.ID, resourceName);
            }
            final int id = resolvedId;
            if (id != 0) {
                View lateParent = sourceButtonView;
                while (true) {
                    View found = lateParent.findViewById(id);
                    if (found != null) {
                        containerRef = new WeakReference<>(found);
                        failedSearches = 0;
                        return;
                    }
                    if (lateParent.getParent() instanceof ViewGroup vg) {
                        lateParent = vg;
                    } else {
                        break;
                    }
                }
            }

            failedSearches = Math.min(failedSearches + 1, SEARCH_BACKOFF_MAX_INTERVAL);

            // Useful to prevent initial null error in updateContainerRef() method
            if (skipFirstExceptionLog) {
                skipFirstExceptionLog = false;
                return;
            }

            // Can happen randomly with newer app targets in background playback
            // and sometimes with miniplayer open.
            Logger.printDebug(() -> "Debug: Could not find button overlay: " + resourceName);
        }

        /**
         * Adjusts the container's end margin to reserve space for {@code extraButtonSlots}
         * overlay buttons using the globally calculated {@code widthPercentage}.
         * Skips the layout pass when the computed value hasn't changed.
         */
        void updateMargin(int buttonWidth, int extraButtonSlots, float widthPercentage, boolean refreshTitle) {
            View container = containerRef.get();
            if (container == null) return;

            if (refreshTitle && CHAPTER_TITLE_ID != 0) {
                if (container.findViewById(CHAPTER_TITLE_ID) instanceof TextView tv) {
                    if (tv.getMaxWidth() != Integer.MAX_VALUE) {
                        tv.setMaxWidth(Integer.MAX_VALUE);
                    }
                }
            }

            final int reservedWidth = (int) (extraButtonSlots * widthPercentage * buttonWidth);

            if (!refreshTitle && lastMarginEnd == reservedWidth) return;
            lastMarginEnd = reservedWidth;

            if (container.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params) {
                if (params.getMarginEnd() == reservedWidth) return;
                params.setMarginEnd(reservedWidth);
                container.setLayoutParams(params);
            }
        }
    }

    private static class PlayerOverlayButtonController {
        private final WeakReference<View> buttonRef;
        @Nullable
        private final PlayerOverlayButtonIsEnabledInterface isEnabled;
        private int enabledIndex;
        // Track the ConstantState of the source background to detect real drawable changes.
        @Nullable
        private Drawable.ConstantState sourceBackgroundSnapshot;

        private PlayerOverlayButtonController(View newButton,
                                              @Nullable PlayerOverlayButtonIsEnabledInterface enabledInterface) {
            buttonRef = new WeakReference<>(newButton);
            isEnabled = enabledInterface;
        }

        private void updateLayoutFromSourceButton(View source, @Nullable View muteButton, float spacingPercentage,
                                                  @Nullable Drawable sourceButtonBackground,
                                                  @Nullable Drawable.ConstantState newConstantState) {
            View button = buttonRef.get();
            if (button == null) return;
            if (enabledIndex < 0) {
                if (button.getVisibility() != View.GONE) button.setVisibility(View.GONE);
                return;
            }

            final int sourcePaddingLeft = source.getPaddingLeft();
            final int sourcePaddingTop = source.getPaddingTop();
            final int sourcePaddingRight = source.getPaddingRight();
            final int sourcePaddingBottom = source.getPaddingBottom();

            if (!(sourcePaddingLeft == button.getPaddingLeft()
                    && sourcePaddingTop == button.getPaddingTop()
                    && sourcePaddingRight == button.getPaddingRight()
                    && sourcePaddingBottom == button.getPaddingBottom())
            ) {
                ViewGroup.LayoutParams sourceLayoutParams = source.getLayoutParams();
                // The parent requires its own LayoutParams type (ConstraintSet.clone() casts
                // every child on 21.40+), but sharing the fullscreen button's instance breaks
                // the layout, so the button's own instance is reused.
                ViewGroup.LayoutParams layoutParams = button.getLayoutParams();
                layoutParams.width = sourceLayoutParams.width;
                layoutParams.height = sourceLayoutParams.height;

                if (layoutParams instanceof ViewGroup.MarginLayoutParams buttonMargins
                        && sourceLayoutParams instanceof ViewGroup.MarginLayoutParams sourceMargins) {
                    buttonMargins.leftMargin = sourceMargins.leftMargin;
                    buttonMargins.topMargin = sourceMargins.topMargin;
                    buttonMargins.rightMargin = sourceMargins.rightMargin;
                    buttonMargins.bottomMargin = sourceMargins.bottomMargin;
                    buttonMargins.setMarginStart(sourceMargins.getMarginStart());
                    buttonMargins.setMarginEnd(sourceMargins.getMarginEnd());
                }

                button.setLayoutParams(layoutParams);
                button.setPadding(
                        sourcePaddingLeft,
                        sourcePaddingTop,
                        sourcePaddingRight,
                        sourcePaddingBottom
                );
            }

            // Convert from 0 indexing to 1 indexing.
            final int buttonNumber = enabledIndex + (HIDE_FULLSCREEN_BUTTON_ENABLED ? 0 : 1);
            final float buttonSpacing = spacingPercentage * source.getWidth();
            // The buttons after the mute button continue from its left, and a button in the place
            // of the hidden fullscreen button stays there.
            final float xOffset = muteButton != null && buttonNumber > 0
                    ? (int) (muteButton.getX() - buttonNumber * buttonSpacing)
                    : (int) (source.getX() - buttonNumber * buttonSpacing);

            if (button.getX() != xOffset) {
                button.setX(xOffset);
            }

            float positionY = source.getY();
            if (HIDE_FULLSCREEN_BUTTON_ENABLED) {
                positionY += HidePlayerOverlayButtonsPatch.FULLSCREEN_HIDDEN_Y_OFFSET;
            }
            if (button.getY() != positionY) {
                button.setY(positionY);
            }

            if (sourceBackgroundSnapshot != newConstantState) {
                // Use newDrawable() instead of mutate() so each button gets a
                // fully independent Drawable instance with its own hotspot/ripple
                // state. mutate() only isolates color/alpha state but still shares
                // the ConstantState hotspot, causing the ripple to fire on every
                // button that references the same source drawable simultaneously.
                Drawable newBackground = newConstantState != null
                        ? newConstantState.newDrawable().mutate()
                        : sourceButtonBackground;
                button.setBackground(
                        HidePlayerOverlayButtonsPatch.applyControlButtonsBackgroundOpacity(newBackground));
                sourceBackgroundSnapshot = newConstantState;
            }

            applyIconShadow(button);

            final float sourceButtonAlpha = source.getAlpha();
            if (button.getAlpha() != sourceButtonAlpha) {
                button.setAlpha(sourceButtonAlpha);
            }

            final int sourceButtonVisibility = source.getVisibility();
            if (button.getVisibility() != sourceButtonVisibility) {
                button.setVisibility(sourceButtonVisibility);
            }

        }
    }

    private static final Boolean HIDE_FULLSCREEN_BUTTON_ENABLED = Settings.HIDE_FULLSCREEN_BUTTON.get();

    /** Top bar: video title container */
    private static final MarginAdjustableContainer videoHeadingContainer =
            new MarginAdjustableContainer("player_video_heading");

    /** Bottom bar: chapter chip container */
    private static final MarginAdjustableContainer chapterTitleContainer =
            new MarginAdjustableContainer("time_bar_chapter_title_container");

    private static WeakReference<View> ytSourceButtonRef = new WeakReference<>(null);

    /**
     * Mute button of YouTube, to the left of the fullscreen button. Only some versions and accounts have it.
     */
    private static final int MUTE_TOGGLE_BUTTON_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "mute_toggle_button");
    private static WeakReference<View> ytMuteButtonRef = new WeakReference<>(null);

    private static final List<PlayerOverlayButtonController> buttonControllers = new ArrayList<>();

    /** ConstantState of the fullscreen button background the opacity was last applied to. */
    @Nullable
    private static Drawable.ConstantState sourceButtonBackgroundSnapshot;

    /**
     * The app assigns the circle background after the view exists, so this re-checks on every
     * pre-draw pass and only does work when the drawable is actually replaced.
     */
    private static void styleSourceButtonBackground(View sourceButton) {
        Drawable background = sourceButton.getBackground();
        if (background == null) return;

        // A null state cannot be tracked, so fall through and rely on mutate() being idempotent.
        Drawable.ConstantState state = background.getConstantState();
        if (state != null && state == sourceButtonBackgroundSnapshot) return;

        Drawable styled = HidePlayerOverlayButtonsPatch.applyControlButtonsBackgroundOpacity(background);
        if (styled != background) {
            sourceButton.setBackground(styled);
        }
        sourceButtonBackgroundSnapshot = styled.getConstantState();
    }

    /**
     * Returns the button width percentage based on the number of extra button slots needed,
     * so buttons don't overlap the video time bar.
     */
    private static float getButtonWidthPercentage(int extraButtons, View view) {
        if (extraButtons <= 1) return 1.0f;

        // Landscape has far more horizontal room than portrait, so buttons don't need to
        // pack as tightly to stay clear of the time bar even as more of them are added.
        boolean landscape = view.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        float minPercentage = landscape ? 0.80f : 0.60f;

        // Keep spacing progression to avoid overlapping the time bar.
        return Math.max(minPercentage, 1.10f - extraButtons * 0.10f);
    }

    /**
     * Video-heading end margin is initialized and kept correct even when no lower
     * overlay buttons (speed, quality, etc.) have been added.
     */
    public static void initializeHeadingFromUpperButton(View containerView) {
        Utils.verifyOnMainThread();

        if (!(containerView.getParent() instanceof ViewGroup containerViewGroup)) return;

        videoHeadingContainer.updateContainerRef(containerViewGroup);

        int totalUpperButtons = LegacyPlayerControlButton.getTotalUpperButtonCount();
        float spacingPercentage = getButtonWidthPercentage(totalUpperButtons, containerViewGroup);

        videoHeadingContainer.updateMargin(BUTTON_WIDTH, totalUpperButtons, spacingPercentage, true);
    }

    @Nullable
    private static ViewGroup updateRefsFromSourceButton(View sourceButton) {
        Utils.verifyOnMainThread();

        if (!(sourceButton.getParent() instanceof ViewGroup sourceButtonViewGroup)) {
            Logger.printException(() -> "Unknown button parent: " + sourceButton.getParent());
            return null;
        }

        observeSource(sourceButton);

        // Locate chapter container once; subsequent calls are no-ops.
        chapterTitleContainer.updateContainerRef(sourceButtonViewGroup);

        return sourceButtonViewGroup;
    }

    /**
     * Adds an icon button to the player overlay, positioned to the left of {@code sourceButton}.
     * <p>
     * On first call, resolves the chapter title and video heading containers so their end margins
     * can be kept clear of overlay buttons on every subsequent pre-draw pass.
     *
     * @param sourceButton        the existing player button used as a position and style anchor.
     * @param drawableName        resource name of the drawable to display inside the button.
     * @param onClickListener     invoked when the button is tapped.
     * @param onLongClickListener invoked when the button is long-pressed.
     */
    @Nullable
    public static ImageView addButton(View sourceButton,
                                      String drawableName,
                                      View.OnClickListener onClickListener,
                                      View.OnLongClickListener onLongClickListener) {
        return addButton(sourceButton, drawableName, null, onClickListener, onLongClickListener);
    }

    /**
     * Adds an icon button to the player overlay, positioned to the left of {@code sourceButton}.
     * <p>
     * On first call, resolves the chapter title and video heading containers so their end margins
     * can be kept clear of overlay buttons on every subsequent pre-draw pass.
     *
     * @param sourceButton        the existing player button used as a position and style anchor.
     * @param drawableName        resource name of the drawable to display inside the button.
     * @param isEnabled           allows selectively showing/hiding the overlay button.
     * @param onClickListener     invoked when the button is tapped.
     * @param onLongClickListener invoked when the button is long-pressed.
     */
    @Nullable
    public static ImageView addButton(View sourceButton,
                                      String drawableName,
                                      PlayerOverlayButtonIsEnabledInterface isEnabled,
                                      View.OnClickListener onClickListener,
                                      View.OnLongClickListener onLongClickListener) {
        return addButton(
                sourceButton,
                new ImageView(sourceButton.getContext()),
                drawableName,
                isEnabled,
                onClickListener,
                onLongClickListener
        );
    }

    /**
     * Adds a caller provided button to the player overlay, using the same layout, background
     * and positioning as the built-in overlay buttons. Used for buttons that draw more than
     * an icon, such as a progress indicator.
     *
     * @param sourceButton        the existing player button used as a position and style anchor.
     * @param button              the button to add.
     * @param drawableName        resource name of the drawable to display inside the button.
     * @param onClickListener     invoked when the button is tapped.
     * @param onLongClickListener invoked when the button is long-pressed.
     * @return the added button, or {@code null} if the button could not be added.
     */
    @Nullable
    public static <T extends ImageView> T addButton(View sourceButton,
                                                    T button,
                                                    String drawableName,
                                                    View.OnClickListener onClickListener,
                                                    View.OnLongClickListener onLongClickListener) {
        return addButton(sourceButton, button, drawableName, null, onClickListener, onLongClickListener);
    }

    /**
     * Adds a caller provided button to the player overlay, using the same layout, background
     * and positioning as the built-in overlay buttons. Used for buttons that draw more than
     * an icon, such as a progress indicator.
     *
     * @param sourceButton        the existing player button used as a position and style anchor.
     * @param button              the button to add.
     * @param drawableName        resource name of the drawable to display inside the button.
     * @param isEnabled           allows selectively showing/hiding the overlay button.
     * @param onClickListener     invoked when the button is tapped.
     * @param onLongClickListener invoked when the button is long-pressed.
     * @return the added button, or {@code null} if the button could not be added.
     */
    @Nullable
    public static <T extends ImageView> T addButton(View sourceButton,
                                                    T button,
                                                    String drawableName,
                                                    @Nullable PlayerOverlayButtonIsEnabledInterface isEnabled,
                                                    View.OnClickListener onClickListener,
                                                    View.OnLongClickListener onLongClickListener) {
        ViewGroup sourceButtonViewGroup = updateRefsFromSourceButton(sourceButton);
        if (sourceButtonViewGroup == null) return null;

        button.setId(View.generateViewId());
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setImageResource(ResourceUtils.getIdentifierOrThrow(
                ResourceType.DRAWABLE, drawableName)
        );
        button.setOnClickListener(view -> {
            if (onClickListener != null) {
                onClickListener.onClick(view);
            }
            PlayerIcons.animate(button);
        });
        button.setOnLongClickListener(onLongClickListener == null ? null : view -> {
            final boolean consumed = onLongClickListener.onLongClick(view);
            PlayerIcons.animate(button);
            return consumed;
        });
        sourceButtonViewGroup.addView(button);

        buttonControllers.add(new PlayerOverlayButtonController(button, isEnabled));
        return button;
    }

    /**
     * Adds a text-only button to the player overlay, positioned to the left of {@code sourceButton}.
     * <p>
     * On first call, resolves the chapter title and video heading containers so their end margins
     * can be kept clear of overlay buttons on every subsequent pre-draw pass.
     *
     * @param sourceButton        the existing player button used as a position and style anchor.
     * @param onClickListener     invoked when the button is tapped.
     * @param onLongClickListener invoked when the button is long-pressed.
     * @return the created {@link TextView}, or {@code null} if the button could not be added.
     */
    @Nullable
    public static TextView addButtonWithTextOverlay(View sourceButton,
                                                    View.OnClickListener onClickListener,
                                                    View.OnLongClickListener onLongClickListener) {
        return addButtonWithTextOverlay(sourceButton, null, onClickListener, onLongClickListener);
    }

    /**
     * Adds a text-only button to the player overlay, positioned to the left of {@code sourceButton}.
     * <p>
     * On first call, resolves the chapter title and video heading containers so their end margins
     * can be kept clear of overlay buttons on every subsequent pre-draw pass.
     *
     * @param sourceButton        the existing player button used as a position and style anchor.
     * @param isEnabled           allows selectively showing/hiding the overlay button.
     * @param onClickListener     invoked when the button is tapped.
     * @param onLongClickListener invoked when the button is long-pressed.
     * @return the created {@link TextView}, or {@code null} if the button could not be added.
     */
    @Nullable
    public static TextView addButtonWithTextOverlay(View sourceButton,
                                                    @Nullable PlayerOverlayButtonIsEnabledInterface isEnabled,
                                                    View.OnClickListener onClickListener,
                                                    View.OnLongClickListener onLongClickListener) {
        ViewGroup sourceButtonViewGroup = updateRefsFromSourceButton(sourceButton);
        if (sourceButtonViewGroup == null) return null;

        // TextView itself is the tappable surface.
        TextView textOverlay = new TextView(sourceButton.getContext());
        textOverlay.setId(View.generateViewId());
        textOverlay.setGravity(Gravity.CENTER);
        PlayerIcons.styleText(textOverlay);
        textOverlay.setOnClickListener(onClickListener);
        textOverlay.setOnLongClickListener(onLongClickListener);
        sourceButtonViewGroup.addView(textOverlay);

        buttonControllers.add(new PlayerOverlayButtonController(textOverlay, isEnabled));

        return textOverlay;
    }

    /**
     * Exposes a button to accessibility services as a toggle,
     * so screen readers announce whether its feature is on or off.
     */
    public static void setToggleAccessibilityDelegate(View button, BooleanSupplier isChecked) {
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            @SuppressWarnings("deprecation")
            public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(ToggleButton.class.getName());
                info.setCheckable(true);
                // setChecked(int) is API 36 only, the boolean version still works on every version.
                info.setChecked(isChecked.getAsBoolean());
            }
        });
    }

    /**
     * @return The mute button of YouTube beside the fullscreen button, or null if it is not shown.
     */
    @Nullable
    static View getShownMuteButton() {
        View source = ytSourceButtonRef.get();
        if (MUTE_TOGGLE_BUTTON_ID == 0 || source == null
                || !(source.getParent() instanceof ViewGroup sourceParent)) {
            return null;
        }

        View muteButton = ytMuteButtonRef.get();
        if (muteLookupPending || (muteButton != null && !muteButton.isAttachedToWindow())) {
            muteLookupPending = false;
            View found = sourceParent.findViewById(MUTE_TOGGLE_BUTTON_ID);
            if (found != muteButton) ytMuteButtonRef = new WeakReference<>(found);
            muteButton = found;
        }

        return muteButton != null && muteButton.getVisibility() == View.VISIBLE ? muteButton : null;
    }

    private static boolean muteLookupPending = true;
    static final class LayoutState {
        private boolean layoutChanged = true;
        private int hiddenVisibility = -1;
        private int hiddenButtonCount = -1;

        void invalidate() {
            layoutChanged = true;
        }

        void reset() {
            invalidate();
            hiddenVisibility = -1;
        }

        boolean needsRefresh() {
            return layoutChanged || hiddenVisibility != -1;
        }

        boolean canSkip(int visibility, float alpha, int count) {
            return (visibility != View.VISIBLE || alpha == 0f)
                    && hiddenVisibility == visibility && hiddenButtonCount == count;
        }

        void synced(int visibility, float alpha, int count) {
            hiddenVisibility = visibility != View.VISIBLE || alpha == 0f ? visibility : -1;
            hiddenButtonCount = count;
            layoutChanged = false;
        }
    }

    private static final LayoutState layoutState = new LayoutState();

    // The native mute button and chapter title may be inflated after the source.
    // Cache missing views too, but retry on the next layout or source replacement.
    private static final ViewTreeObserver.OnGlobalLayoutListener onLayout = layoutState::invalidate;

    // Synchronize the last frame of a fade, then wait for a change. Visible controls
    // still follow translations, dynamic availability and alpha on every draw.
    private static final ViewTreeObserver.OnPreDrawListener layoutButtons = () -> {
        View source = ytSourceButtonRef.get();
        if (source == null || !source.isAttachedToWindow()) return true;
        try {
            int count = buttonControllers.size();
            int visibility = source.getVisibility();
            float alpha = source.getAlpha();
            if (layoutState.canSkip(visibility, alpha, count)) return true;
            if (source.getParent() instanceof View parent && (parent.getAlpha() == 0f || !parent.isShown())) {
                return true;
            }

            boolean refresh = layoutState.needsRefresh();
            if (refresh) {
                muteLookupPending = true;
                chapterTitleContainer.updateContainerRef(source);
            }
            styleSourceButtonBackground(source);
            Drawable background = source.getBackground();
            Drawable.ConstantState backgroundState = background == null ? null : background.getConstantState();
            int enabled = 0;
            for (int i = 0; i < count; i++) {
                PlayerOverlayButtonController controller = buttonControllers.get(i);
                controller.enabledIndex = controller.buttonRef.get() != null
                        && (controller.isEnabled == null || controller.isEnabled.isButtonCurrentlyEnabled())
                        ? enabled++ : -1;
            }
            View mute = getShownMuteButton();
            int slots = Math.max(0, enabled - (HIDE_FULLSCREEN_BUTTON_ENABLED ? 1 : 0))
                    + (mute == null ? 0 : 1);
            float spacing = getButtonWidthPercentage(slots, source);
            int width = source.getWidth();
            chapterTitleContainer.updateMargin(width > 0 ? width : BUTTON_WIDTH, slots, spacing, refresh);
            for (int i = 0; i < count; i++) {
                buttonControllers.get(i).updateLayoutFromSourceButton(source, mute, spacing, background, backgroundState);
            }
            layoutState.synced(visibility, alpha, count);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not update overlay button layout", ex);
        }
        return true;
    };

    private static final View.OnAttachStateChangeListener sourceAttachment = new View.OnAttachStateChangeListener() {
        @Override
        public void onViewAttachedToWindow(View view) {
            layoutState.reset();
            view.getViewTreeObserver().addOnGlobalLayoutListener(onLayout);
            view.getViewTreeObserver().addOnPreDrawListener(layoutButtons);
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            view.getViewTreeObserver().removeOnGlobalLayoutListener(onLayout);
            view.getViewTreeObserver().removeOnPreDrawListener(layoutButtons);
        }
    };

    private static void observeSource(View source) {
        View previous = ytSourceButtonRef.get();
        if (previous == source) return;
        if (previous != null) {
            previous.removeOnAttachStateChangeListener(sourceAttachment);
            if (previous.isAttachedToWindow()) sourceAttachment.onViewDetachedFromWindow(previous);
        }
        buttonControllers.clear();
        chapterTitleContainer.containerRef.clear();
        chapterTitleContainer.lastSearchRootRef.clear();
        chapterTitleContainer.lastMarginEnd = -1;
        ytMuteButtonRef.clear();
        muteLookupPending = true;
        sourceButtonBackgroundSnapshot = null;
        ytSourceButtonRef = new WeakReference<>(source);
        source.addOnAttachStateChangeListener(sourceAttachment);
        if (source.isAttachedToWindow()) sourceAttachment.onViewAttachedToWindow(source);
    }

    public static void initializeButton(View controlsViewGroup) {
        Utils.verifyOnMainThread();
        try {
            observeSource(controlsViewGroup);
            chapterTitleContainer.updateContainerRef(controlsViewGroup);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to initialize overlay button layout", ex);
        }
    }
}
