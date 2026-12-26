/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

@SuppressWarnings("unused")
public class RemoveSubRedditDialogPatch {
    private static final boolean REMOVE_NOTIFICATION_DIALOG = Settings.REMOVE_NOTIFICATION_DIALOG.get();

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    private static boolean shouldRemoveNsfwDialog() {
        return Settings.REMOVE_NSFW_DIALOG.get() && !PermanentNsfwPatch.isEnabled();
    }

    @Nullable
    private static Activity findActivity(Dialog dialog) {
        Activity owner = dialog.getOwnerActivity();
        if (owner != null) {
            return owner;
        }
        Context context = dialog.getContext();
        while (context instanceof ContextWrapper wrapper) {
            if (context instanceof Activity activity) {
                return activity;
            }
            Context base = wrapper.getBaseContext();
            if (base == context) {
                break;
            }
            context = base;
        }
        return null;
    }

    /**
     * Injection point.
     */
    public static boolean spoofHasBeenVisitedStatus(boolean hasBeenVisited) {
        return shouldRemoveNsfwDialog() || hasBeenVisited;
    }

    /**
     * Injection point.
     */
    public static void dismissNSFWDialog(Object customDialog) {
        try {
            if (!shouldRemoveNsfwDialog() || !(customDialog instanceof Dialog dialog)) {
                return;
            }
            Activity activity = findActivity(dialog);
            if (activity != null && (activity.isFinishing() || activity.isDestroyed())) {
                return;
            }
            if (!dialog.isShowing()) {
                dialog.show();
            }
            Window window = dialog.getWindow();
            if (window != null) {
                WindowManager.LayoutParams params = window.getAttributes();
                params.height = 0;
                params.width = 0;

                // Change the size of dialog to 0.
                window.setAttributes(params);

                // Disable dialog's background dim.
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);

                // Hide DecorView.
                View decorView = window.getDecorView();
                decorView.setVisibility(View.GONE);

                // Dismiss dialog.
                dialog.dismiss();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "dismissNSFWDialog failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static boolean spoofLoggedInStatus(boolean isLoggedIn) {
        return !REMOVE_NOTIFICATION_DIALOG && isLoggedIn;
    }
}
