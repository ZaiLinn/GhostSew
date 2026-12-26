/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.app.DialogFragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toolbar;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.LinkedHashSet;
import java.util.Set;

import app.morphe.extension.reddit.settings.preference.RedditPreferenceFragment;
import app.morphe.extension.reddit.settings.search.RedditSearchViewController;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.reddit.ui.MorpheSettingsIconVectorDrawable;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function2;

@SuppressWarnings({"deprecation", "unused"})
public class RedditActivityHook {
    private static final Drawable MORPHE_ICON = MorpheSettingsIconVectorDrawable.getIcon();
    private static final String MORPHE_LABEL = "Morphe";
    private static final String EXTRA_INITIAL_URL = "com.reddit.extra.initial_url";

    /**
     * Keys of the Compose settings rows. The privacy policy row is copied as the Morphe settings row.
     * 2026.30.0+
     */
    private static final String PRIVACY_POLICY_ROW_KEY = "key_pref_privacy_policy";
    private static final String MORPHE_SETTING_ROW_KEY = "key_pref_morphe";
    private static final String MORPHE_SETTINGS_DIALOG_TAG = "morphe_settings";
    private static final String MORPHE_SETTINGS_ICON_DRAWABLE = "morphe_settings_icon_reddit";

    /**
     * Draws the Morphe icon in the leading icon slot of the Compose settings row.
     */
    private static final Function2<Object, Object, Object> MORPHE_ICON_COMPOSABLE = new MorpheIconComposable();

    /**
     * Compose settings row of the app. The interface and its methods are added during patching.
     * 2026.30.0+
     */
    public interface ComposeSettingRow {
        String patch_getKey();

        /**
         * @return A copy of this row with another key.
         */
        Object patch_copyWithKey(String key);
    }

    /**
     * Injection point.
     * 2026.29.0 and older.
     */
    public static Drawable getSettingIcon() {
        return MORPHE_ICON;
    }

    /**
     * Injection point.
     */
    public static String getSettingLabel() {
        return MORPHE_LABEL;
    }

    /**
     * Toolbar of the open settings dialog, so the settings screens can change its title.
     * Weakly held, so no destroyed activity is leaked.
     */
    private static WeakReference<Toolbar> settingsToolbar;

    /**
     * Sets the title of the toolbar of the settings dialog to the current settings screen.
     */
    public static void setSettingsToolbarTitle(CharSequence title) {
        Toolbar toolbar = settingsToolbar != null ? settingsToolbar.get() : null;
        if (toolbar != null) {
            toolbar.setTitle(title);
        }
    }

    /**
     * Injection point.
     */
    public static Function0<Object> getGoogleSignInFunction() {
        // Must use anonymous declaration.
        // Using a lambda creates a different bytecode that doesn't work.
        // noinspection Convert2Lambda
        return new Function0<>() {
            @Override
            public Object invoke() {
                Utils.showToastLong(str("morphe_google_signin_not_available_toast"));
                return null;
            }
        };
    }

    /**
     * Injection point.
     */
    public static boolean hook(Activity activity) {
        if (isMorpheSettingsActivity(activity)) {
            initialize(activity);
            return true;
        }

        return false;
    }

    private static boolean isMorpheSettingsActivity(Activity activity) {
        return MORPHE_LABEL.equals(activity.getIntent().getStringExtra(EXTRA_INITIAL_URL));
    }

    /**
     * Injection point.
     * 2026.29.0 and older.
     * <p>
     * Overrides {@link Activity#finish()} of the settings activity.
     *
     * @return If the restart dialog is shown, and the original finish method must not run yet.
     */
    public static boolean handleFinish(Activity activity) {
        if (!isMorpheSettingsActivity(activity)) {
            return false;
        }

        RedditSearchViewController search = getSearchController();
        if (search != null && search.handleBackPress()) return true;
        return AbstractPreferenceFragment.showRestartDialogIfNeeded(activity);
    }

    /**
     * Injection point.
     */
    public static Intent initializeByIntent(Context context) {
        Intent intent = new Intent();
        intent.setClassName(context, "com.reddit.webembed.browser.WebBrowserActivity");
        intent.putExtra(EXTRA_INITIAL_URL, MORPHE_LABEL);
        return intent;
    }

    private static WeakReference<RedditSearchViewController> settingsSearch;
    private static WeakReference<RedditPreferenceFragment> settingsSearchOwner;

    private static RedditSearchViewController getSearchController() {
        return settingsSearch != null ? settingsSearch.get() : null;
    }

    public static void initializeSearch(RedditPreferenceFragment fragment) {
        Toolbar toolbar = settingsToolbar != null ? settingsToolbar.get() : null;
        Activity activity = fragment.getActivity();
        if (toolbar == null || activity == null) return;
        if (getSearchController() != null) {
            if (settingsSearchOwner != null && settingsSearchOwner.get() == fragment) return;
            destroySearch();
        }
        MorpheSettingsDialog dialog = fragment.getParentFragment() instanceof MorpheSettingsDialog parent
                ? parent : null;
        Window window = dialog != null && dialog.getDialog() != null
                ? dialog.getDialog().getWindow() : activity.getWindow();
        if (window == null) return;
        Runnable navigateUp = () -> {
            if (dialog != null) dialog.navigateUpOrClose();
            else if (fragment.getFragmentManager().getBackStackEntryCount() > 0) {
                RedditPreferenceFragment.navigateUp(fragment.getFragmentManager());
            } else activity.finish();
        };
        settingsSearch = new WeakReference<>(new RedditSearchViewController(
                activity, toolbar, fragment, toolbar.getRootView(), window, navigateUp));
        settingsSearchOwner = new WeakReference<>(fragment);
    }

    public static void destroySearch() {
        RedditSearchViewController search = getSearchController();
        if (search != null) search.destroy();
        settingsSearch = null;
        settingsSearchOwner = null;
    }

    public static void destroySearch(RedditPreferenceFragment owner) {
        if (settingsSearchOwner == null || settingsSearchOwner.get() != owner) return;
        destroySearch();
        settingsToolbar = null;
    }

    public static void highlightSearchResult(android.widget.ListView list, int position) {
        RedditSearchViewController search = getSearchController();
        if (search != null) search.highlightResult(list, position);
    }

    private static Toolbar createSettingsToolbar(Activity activity, Runnable navigateUp, FragmentManager manager) {
        boolean modernStyle = RedditSettingsStyle.isModernStyle();
        int appForegroundColor = modernStyle ? RedditSettingsStyle.getTextColor() : ThemeUtils.getAppForegroundColor();
        int appBackgroundColor = modernStyle ? RedditSettingsStyle.getBackgroundColor() : ThemeUtils.getAppBackgroundColor();
        int titleColor = modernStyle ? RedditSettingsStyle.getTitleColor() : appForegroundColor;
        final int actionBarSize;
        TypedValue tv = new TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.actionBarSize, tv, true)) {
            actionBarSize = TypedValue.complexToDimensionPixelSize(tv.data, activity.getResources().getDisplayMetrics());
        } else {
            actionBarSize = (int) (56 * activity.getResources().getDisplayMetrics().density);
        }

        Toolbar toolbar = new Toolbar(activity);
        toolbar.setLayoutParams(new LinearLayout.LayoutParams(-1, actionBarSize));
        toolbar.setBackgroundColor(appBackgroundColor);
        toolbar.setTitle(MORPHE_LABEL);
        toolbar.setTitleTextColor(titleColor);
        boolean isDark = Utils.isDarkModeEnabled();
        toolbar.setElevation(modernStyle ? (isDark ? Dim.dp1 : Dim.dp6) : Dim.dp2);
        if (modernStyle && !isDark) {
            toolbar.setTranslationZ(Dim.dp2);
        }

        toolbar.post(() -> {
            TextView titleTextView = Utils.getChildView(toolbar, false,
                    view -> view instanceof TextView);
            if (titleTextView != null) {
                if (modernStyle) {
                    RedditSettingsStyle.styleToolbarTitle(titleTextView);
                } else {
                    titleTextView.setTextSize(18);
                }
            }
        });

        // The host icon only ships with Reddit. X uses the shared Morphe vector.
        int backId = ResourceUtils.getDrawableIdentifier("icon_arrow_back");
        if (backId == 0) backId = ResourceUtils.getDrawableIdentifier("morphe_settings_toolbar_arrow_left");
        Drawable backIcon = backId == 0 ? null : activity.getDrawable(backId);
        if (backIcon != null) {
            backIcon = backIcon.mutate();
            backIcon.setTint(appForegroundColor);
            toolbar.setNavigationIcon(backIcon);
        }
        toolbar.setNavigationOnClickListener(v -> navigateUp.run());
        // The settings screens change the title to the current screen level.
        settingsToolbar = new WeakReference<>(toolbar);

        return toolbar;
    }

    /**
     * Injection point.
     */
    public static void initialize(Activity activity) {
        updateDarkModeStatus(activity);
        if (RedditSettingsStyle.isModernStyle()) RedditSettingsStyle.loadThemeColors(activity);
        int fragmentId = ResourceUtils.getIdIdentifier("morphe_settings_fragments");
        FrameLayout fragment = new FrameLayout(activity);
        fragment.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        fragment.setId(fragmentId);

        LinearLayout linearLayout = new LinearLayout(activity);
        linearLayout.setLayoutParams(new LinearLayout.LayoutParams(-1, -1));
        linearLayout.setOrientation(LinearLayout.VERTICAL);
        linearLayout.setFitsSystemWindows(true);
        linearLayout.setTransitionGroup(true);
        linearLayout.setBackgroundColor(RedditSettingsStyle.isModernStyle()
                ? RedditSettingsStyle.getBackgroundColor() : ThemeUtils.getAppBackgroundColor());
        Toolbar toolbar = createSettingsToolbar(activity, () -> {
            if (activity.getFragmentManager().getBackStackEntryCount() > 0) {
                RedditPreferenceFragment.navigateUp(activity.getFragmentManager());
            } else {
                activity.finish();
            }
        }, activity.getFragmentManager());
        linearLayout.addView(RedditSearchViewController.wrapToolbar(activity, toolbar));
        linearLayout.addView(fragment, new LinearLayout.LayoutParams(-1, 0, 1));
        linearLayout.setSystemUiVisibility(Utils.isDarkModeEnabled() ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        activity.setContentView(linearLayout);

        activity.getFragmentManager()
                .beginTransaction()
                .replace(fragmentId, new RedditPreferenceFragment(), RedditPreferenceFragment.MAIN_SCREEN_TAG)
                .commit();
    }

    /**
     * Injection point.
     */
    public static boolean isAcknowledgment(Enum<?> e) {
        return e != null && "ACKNOWLEDGMENTS".equals(e.name());
    }

    /**
     * Injection point.
     * 2026.25.0 - 2026.29.0
     */
    public static boolean openMorpheSettings(Activity activity, Uri uri) {
        if (uri != null && uri.toString().equals(ResourceUtils.getString("privacy_policy_uri"))) {
            showSettingsDialog(activity);
            return true;
        }
        return false;
    }

    /**
     * Injection point.
     * 2026.30.0+
     *
     * @param rows All Compose settings rows of the app.
     * @return The rows and the Morphe settings row, a copy of the privacy policy row.
     */
    public static Set<Object> addMorpheSettingRow(Set<Object> rows) {
        try {
            for (Object row : rows) {
                if (row instanceof ComposeSettingRow settingRow
                        && PRIVACY_POLICY_ROW_KEY.equals(settingRow.patch_getKey())) {
                    Set<Object> newRows = new LinkedHashSet<>(rows);
                    newRows.add(settingRow.patch_copyWithKey(MORPHE_SETTING_ROW_KEY));
                    return newRows;
                }
            }
            Logger.printException(() -> "Privacy policy settings row not found");
        } catch (Exception ex) {
            Logger.printException(() -> "addMorpheSettingRow failure", ex);
        }
        return rows;
    }

    /**
     * Modified during patching.
     *
     * @return If the privacy policy link of the app settings opens the Morphe settings,
     *         so the Morphe settings must show the privacy policy link instead.
     */
    public static boolean isPrivacyPolicyReplaced() {
        return false;
    }

    /**
     * Injection point.
     * 2026.30.0+
     *
     * @param key The key of a Compose settings row.
     * @return If the row is the Morphe settings row.
     */
    public static boolean isMorpheSettingRow(String key) {
        return MORPHE_SETTING_ROW_KEY.equals(key);
    }

    /**
     * Injection point.
     * 2026.30.0+
     *
     * @return The leading icon of the Morphe settings row.
     */
    public static Function2<Object, Object, Object> getSettingIconComposable() {
        return MORPHE_ICON_COMPOSABLE;
    }

    /**
     * Injection point.
     * 2026.30.0+
     *
     * @param original The original click handler of the row, which captures the Compose context.
     * @return A click handler that opens the Morphe settings.
     */
    public static Function0<Object> getSettingOnClick(Function0<?> original) {
        final Activity rowActivity = findActivity(original);

        // Must use anonymous declaration.
        // noinspection Convert2Lambda
        return new Function0<>() {
            @Override
            public Object invoke() {
                showSettingsDialog(activityOrLastCreated(rowActivity));
                return null;
            }
        };
    }

    /**
     * @return The activity of a Context captured by a Kotlin lambda, or null if none is found.
     */
    private static Activity findActivity(Object lambda) {
        if (lambda == null) return null;
        try {
            for (Field field : lambda.getClass().getDeclaredFields()) {
                if (field.getType().isPrimitive()) continue;
                field.setAccessible(true);
                Activity activity = unwrapActivity(field.get(lambda));
                if (activity != null) {
                    return activity;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "findActivity failure", ex);
        }
        return null;
    }

    private static Activity unwrapActivity(Object object) {
        Object context = object;
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) {
                return (Activity) context;
            }
            Context base = ((ContextWrapper) context).getBaseContext();
            if (base == context) break;
            context = base;
        }
        return null;
    }

    /**
     * @return The given activity, or the last created activity if the given one is null or gone.
     *         The last created activity can be destroyed, such as after backing out of a link
     *         that was opened in a second MainActivity.
     */
    @Nullable
    private static Activity activityOrLastCreated(@Nullable Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return Utils.getActivity();
        }
        return activity;
    }

    /**
     * Opens the Morphe settings from app code that has no activity.
     */
    public static void openSettings() {
        openSettings(null);
    }

    /**
     * Opens the Morphe settings on the given activity, or on the last created activity if it is gone.
     */
    public static void openSettings(@Nullable Activity preferred) {
        Activity activity = activityOrLastCreated(preferred);
        if (RedditSettingsStyle.isModernStyle()) {
            showSettingsDialog(activity);
        } else if (activity != null) { // 2026.24.0 and older.
            activity.startActivity(initializeByIntent(activity));
        }
    }

    /**
     * Shows the Morphe settings on top of the current screen.
     */
    public static void showSettingsDialog(Activity activity) {
        showSettingsDialog(activity, new MorpheSettingsDialog());
    }

    public static void showSettingsDialog(Activity activity, MorpheSettingsDialog dialog) {
        try {
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                Logger.printDebug(() -> "No activity to show the settings");
                return;
            }

            FragmentManager fragmentManager = activity.getFragmentManager();
            if (fragmentManager.isStateSaved()) {
                Logger.printDebug(() -> "Activity state is saved, cannot show the settings");
                return;
            }
            // Ignore fast double taps.
            if (fragmentManager.findFragmentByTag(MORPHE_SETTINGS_DIALOG_TAG) != null) {
                return;
            }

            dialog.show(fragmentManager, MORPHE_SETTINGS_DIALOG_TAG);
        } catch (Exception ex) {
            Logger.printException(() -> "showSettingsDialog failure", ex);
        }
    }

    /**
     * Reddit can use a theme that differs from the device night mode.
     * The configuration of the activity has the theme the app is showing.
     */
    private static void updateDarkModeStatus(Activity activity) {
        if (activity == null) return;
        final int nightMode = activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        if (nightMode != Configuration.UI_MODE_NIGHT_UNDEFINED) {
            Utils.setIsDarkModeEnabled(nightMode == Configuration.UI_MODE_NIGHT_YES);
        }
    }

    /**
     * Placeholder that is replaced during patching with a call to the icon composable of the app.
     * Not private, so the nested class calls it directly and not through a synthetic accessor.
     * 2026.30.0+
     *
     * @param composer Compose composer.
     * @param resourceId Vector drawable resource of the icon.
     */
    static void drawSettingIcon(Object composer, int resourceId) {
        // Replaced during patching.
    }

    static final class MorpheIconComposable implements Function2<Object, Object, Object> {
        private int iconResourceId = -1;

        @Override
        public Object invoke(Object composer, Object changed) {
            if (iconResourceId < 0) {
                iconResourceId = ResourceUtils.getDrawableIdentifier(MORPHE_SETTINGS_ICON_DRAWABLE);
            }
            if (iconResourceId != 0) {
                drawSettingIcon(composer, iconResourceId);
            }
            return null;
        }
    }

    public static class MorpheSettingsDialog extends DialogFragment {
        protected RedditPreferenceFragment createSettingsFragment() {
            return new RedditPreferenceFragment();
        }

        @Override
        public void onStart() {
            super.onStart();
            Dialog dialog = getDialog();
            Window window = dialog != null ? dialog.getWindow() : null;
            if (window != null) {
                window.setLayout(-1, -1);
                window.setBackgroundDrawable(new ColorDrawable(RedditSettingsStyle.isModernStyle()
                        ? RedditSettingsStyle.getBackgroundColor() : ThemeUtils.getAppBackgroundColor()));
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setWindowAnimations(0);
            }
        }

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            // Also runs when the dialog is restored after the app theme changes.
            updateDarkModeStatus(getActivity());
            if (RedditSettingsStyle.isModernStyle()) {
                RedditSettingsStyle.loadThemeColors(getActivity());
            }
            // The preference widgets use the text colors of the theme.
            setStyle(STYLE_NO_TITLE, Utils.isDarkModeEnabled()
                    ? android.R.style.Theme_DeviceDefault_NoActionBar
                    : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        }

        @Override
        public Dialog onCreateDialog(Bundle savedInstanceState) {
            return new Dialog(getActivity(), getTheme()) {
                @Override
                @SuppressLint("GestureBackNavigation")
                public void onBackPressed() {
                    navigateUpOrClose();
                }
            };
        }

        /**
         * Closes the settings, after first showing the restart dialog if a changed setting requires it.
         */
        private void closeSettings() {
            if (!AbstractPreferenceFragment.showRestartDialogIfNeeded(getActivity())) {
                dismiss();
            }
        }

        /**
         * Returns to the previous settings screen, or closes the settings on the main screen.
         */
        private void navigateUpOrClose() {
            RedditSearchViewController search = getSearchController();
            if (search != null && search.handleBackPress()) return;
            FragmentManager fragmentManager = getChildFragmentManager();
            if (fragmentManager.getBackStackEntryCount() > 0) {
                RedditPreferenceFragment.navigateUp(fragmentManager);
                return;
            }
            closeSettings();
        }

        @Override
        public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
            Activity activity = getActivity();
            final boolean modernStyle = RedditSettingsStyle.isModernStyle();
            // Icons use the text color of the rows, the title is white or black like the app titles.
            final int appForegroundColor = modernStyle
                    ? RedditSettingsStyle.getTextColor()
                    : ThemeUtils.getAppForegroundColor();
            final int titleColor = modernStyle
                    ? RedditSettingsStyle.getTitleColor()
                    : appForegroundColor;
            final int appBackgroundColor = modernStyle
                    ? RedditSettingsStyle.getBackgroundColor()
                    : ThemeUtils.getAppBackgroundColor();

            // Ensure the dialog window fills the screen and shows the status bar.
            Dialog dialog = getDialog();
            if (dialog != null) {
                Window window = dialog.getWindow();
                if (window != null) {
                    window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                    window.setStatusBarColor(appBackgroundColor);
                    window.setNavigationBarColor(appBackgroundColor);
                    // Dark system bar icons only on a light background.
                    window.getDecorView().setSystemUiVisibility(Utils.isDarkModeEnabled()
                            ? 0
                            : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
                }
            }

            LinearLayout linearLayout = new LinearLayout(activity);
            linearLayout.setLayoutParams(new LinearLayout.LayoutParams(-1, -1));
            linearLayout.setOrientation(LinearLayout.VERTICAL);
            linearLayout.setBackgroundColor(appBackgroundColor);
            linearLayout.setFitsSystemWindows(true);

            Toolbar toolbar = createSettingsToolbar(activity, this::navigateUpOrClose, getChildFragmentManager());
            linearLayout.addView(RedditSearchViewController.wrapToolbar(activity, toolbar));

            final int fragmentId = ResourceUtils.getIdIdentifier("morphe_settings_fragments");
            FrameLayout fragmentContainer = new FrameLayout(activity);
            fragmentContainer.setId(fragmentId);
            linearLayout.addView(fragmentContainer, new LinearLayout.LayoutParams(-1, 0, 1));

            if (savedInstanceState == null && getChildFragmentManager().findFragmentById(fragmentId) == null) {
                getChildFragmentManager().beginTransaction()
                        .replace(fragmentId, createSettingsFragment(),
                                RedditPreferenceFragment.MAIN_SCREEN_TAG)
                        .commit();
            }

            return linearLayout;
        }

    }
}
