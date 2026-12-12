package app.morphe.extension.youtube.patches;

import android.view.View;
import android.view.ViewTreeObserver;

import java.util.WeakHashMap;

/** One persistent pre-draw action per view and feature, registered only while attached. UI thread only. */
public final class AttachedPreDraw {
    // A callback usually captures its view, so keep it on the view, never in this map.
    private final WeakHashMap<View, Boolean> installed = new WeakHashMap<>();

    public void install(View view, ViewTreeObserver.OnPreDrawListener action) {
        if (installed.put(view, Boolean.TRUE) != null) return;
        Listener listener = new Listener(action);
        view.addOnAttachStateChangeListener(listener);
        if (view.isAttachedToWindow()) listener.onViewAttachedToWindow(view);
    }

    private static final class Listener implements View.OnAttachStateChangeListener {
        private final ViewTreeObserver.OnPreDrawListener action;
        private ViewTreeObserver observer;

        Listener(ViewTreeObserver.OnPreDrawListener action) {
            this.action = action;
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            ViewTreeObserver current = view.getViewTreeObserver();
            if (observer == current) return;
            onViewDetachedFromWindow(view);
            current.addOnPreDrawListener(action);
            observer = current;
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(action);
            observer = null;
        }
    }
}
