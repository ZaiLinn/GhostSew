package app.morphe.extension.youtube.patches.playback;

import android.support.v7.widget.RecyclerView;
import android.view.View;
import android.view.ViewTreeObserver;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** UI thread only. The feed and flyouts share the window's draw observer. */
public final class FlyoutMenuObserver implements View.OnAttachStateChangeListener {
    private final BooleanSupplier pending;
    private final Consumer<RecyclerView> inspect;
    private final WeakHashMap<View, Boolean> registered = new WeakHashMap<>();
    private final WeakHashMap<ViewTreeObserver, ArrayList<WeakReference<RecyclerView>>> windows = new WeakHashMap<>();

    public FlyoutMenuObserver(BooleanSupplier pending, Consumer<RecyclerView> inspect) {
        this.pending = pending;
        this.inspect = inspect;
    }

    public void watch(RecyclerView list) {
        if (registered.put(list, Boolean.TRUE) != null) return;
        list.addOnAttachStateChangeListener(this);
        if (list.isAttachedToWindow()) onViewAttachedToWindow(list);
    }

    @Override
    public void onViewAttachedToWindow(View view) {
        ViewTreeObserver tree = view.getViewTreeObserver();
        var lists = windows.computeIfAbsent(tree, observer -> {
            var candidates = new ArrayList<WeakReference<RecyclerView>>();
            // Keep one flag check per window, even after many recycled list bindings.
            observer.addOnDrawListener(() -> {
                if (!pending.getAsBoolean()) return;
                // A menu action can synchronously detach the list.
                for (var ref : new ArrayList<>(candidates)) {
                    RecyclerView list = ref.get();
                    if (list != null && list.isAttachedToWindow() && list.isShown()) {
                        inspect.accept(list);
                        if (!pending.getAsBoolean()) break;
                    }
                }
            });
            return candidates;
        });
        lists.add(new WeakReference<>((RecyclerView) view));
    }

    @Override
    public void onViewDetachedFromWindow(View view) {
        var lists = windows.get(view.getViewTreeObserver());
        if (lists != null) lists.removeIf(ref -> ref.get() == null || ref.get() == view);
    }
}
