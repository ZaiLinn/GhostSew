package io.github.nexalloy.revanced.meta.filter;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Iterator;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ported from Threads Sieve (dev.threads.sieve.ModelFilter).
 * Bindings verified against the original DEX names of Threads 450.0.0.51.78.
 */
public final class ModelFilter {
    private final ScriptFilter script;
    private final boolean homeS, homeT, replyS, replyT;
    private final boolean independentSwitches;
    private final Method immutable;
    private final Method appendAll;
    private final Class<?> immutableType;
    private final Class<?> paging, thread, container, feedRow, packedMedia;

    private static final Object DROPPED = new Object();

    // Rotate half the cache at a time. Keys are weak identity references so a long
    // scroll (or a filtered feed holding rebuilt row wrappers) never pins feed rows
    // or Media models in memory after Instagram drops them. Lookup stays ==-based,
    // not equals-based, so equal-value wrappers never share a cached decision.
    static final class IdentityMemo<V> {
        private static final class Key extends java.lang.ref.WeakReference<Object> {
            private final int hash;

            Key(Object referent, java.lang.ref.ReferenceQueue<Object> queue) {
                super(referent, queue);
                this.hash = System.identityHashCode(referent);
            }

            @Override public int hashCode() {
                return hash;
            }

            @Override public boolean equals(Object other) {
                if (this == other) return true;
                if (!(other instanceof Key)) return false;
                Object mine = get();
                return mine != null && mine == ((Key) other).get();
            }
        }

        private final int limit;
        private final java.lang.ref.ReferenceQueue<Object> queue = new java.lang.ref.ReferenceQueue<>();
        private java.util.HashMap<Key, V> current = new java.util.HashMap<>();
        private java.util.HashMap<Key, V> previous = new java.util.HashMap<>();

        IdentityMemo(int limit) {
            this.limit = limit;
        }

        private void expungeStale() {
            Object stale;
            while ((stale = queue.poll()) != null) {
                removeByIdentity(current, stale);
                removeByIdentity(previous, stale);
            }
        }

        private static <V> void removeByIdentity(java.util.Map<Key, V> map, Object staleKey) {
            var it = map.entrySet().iterator();
            while (it.hasNext()) {
                if (it.next().getKey() == staleKey) {
                    it.remove();
                    break;
                }
            }
        }

        synchronized V get(Object key) {
            if (key == null) return null;
            Key lookup = new Key(key, null);
            V value = current.get(lookup);
            return value == null && !previous.isEmpty() ? previous.get(lookup) : value;
        }

        synchronized void put(Object key, V value) {
            if (key == null) return;
            expungeStale();
            if (current.size() >= limit) {
                previous.clear();
                java.util.HashMap<Key, V> spare = previous;
                previous = current;
                current = spare;
            }
            current.put(new Key(key, queue), value);
        }
    }

    private final IdentityMemo<Object> rowMemo = new IdentityMemo<>(2048);
    private final IdentityMemo<Boolean> blockedMemo = new IdentityMemo<>(4096);

    public ModelFilter(
            ClassLoader loader, ScriptFilter script,
            boolean hs, boolean ht, boolean rs, boolean rt) throws Exception {
        this(loader, script, hs, ht, rs, rt, false);
    }

    static ModelFilter forThreads(ClassLoader loader, ScriptFilter script, boolean s, boolean t) throws Exception {
        return new ModelFilter(loader, script, s, t, s, t, true);
    }

    private ModelFilter(ClassLoader loader, ScriptFilter script,
            boolean hs, boolean ht, boolean rs, boolean rt, boolean independentSwitches) throws Exception {
        this.independentSwitches = independentSwitches;
        this.script = script;
        homeS = hs;
        homeT = ht;
        replyS = rs;
        replyT = rt;
        immutable = Class.forName("X.9zw", false, loader).getDeclaredMethod("A00", Iterable.class);
        immutable.setAccessible(true);
        appendAll = resolveAppend(loader);
        immutableType = immutable.getReturnType();
        paging = Class.forName("X.1gO", false, loader);
        thread = Class.forName("X.2zY", false, loader);
        container = Class.forName("X.1Ky", false, loader);
        feedRow = Class.forName("X.3AD", false, loader);
        packedMedia = Class.forName("X.2ze", false, loader);
    }

    // Threads 450's persistent list builds a new list from the current one.
    // Never call java.util.List.addAll on host data.
    private static Method resolveAppend(ClassLoader loader) {
        try {
            Class<?> type = Class.forName("X.8ea", false, loader);
            Method method = type.getDeclaredMethod("AMb", Collection.class);
            if (method.getReturnType() != type || !List.class.isAssignableFrom(type)) return null;
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    ModelFilter(
            ScriptFilter script, boolean hs, boolean ht, boolean rs, boolean rt,
            Method immutable, Class<?> paging, Class<?> thread, Class<?> container,
            Class<?> feedRow, Class<?> packedMedia) {
        this(script, hs, ht, rs, rt, immutable, paging, thread, container, feedRow, packedMedia, null);
    }

    ModelFilter(
            ScriptFilter script, boolean hs, boolean ht, boolean rs, boolean rt,
            Method immutable, Class<?> paging, Class<?> thread, Class<?> container,
            Class<?> feedRow, Class<?> packedMedia, Method appendAll) {
        this.appendAll = appendAll;
        independentSwitches = false;
        this.script = script;
        homeS = hs;
        homeT = ht;
        replyS = rs;
        replyT = rt;
        this.immutable = immutable;
        immutableType = immutable.getReturnType();
        this.paging = paging;
        this.thread = thread;
        this.container = container;
        this.feedRow = feedRow;
        this.packedMedia = packedMedia;
    }

    // X.1gO.A00 can copy loading flags while retaining the immutable A06 list.
    // Publish the pair together so concurrent collectors cannot mix their results.
    private static final class HomeRows {
        final WeakReference<List<?>> source;
        final WeakReference<List<?>> filtered;

        HomeRows(List<?> source, List<?> filtered) {
            this.source = new WeakReference<>(source);
            this.filtered = source == filtered ? this.source : new WeakReference<>(filtered);
        }
    }

    // For You and Following may emit alternately. Both entries are weak and
    // immutable so racing collectors can only cause a cache miss.
    private volatile HomeRows lastRows;
    private volatile HomeRows otherRows;

    public Object homeState(Object state) throws Exception {
        if (!paging.isInstance(state)) return state;
        List<?> original = (List<?>) field(state, "A06");
        // Only reuse lists implementing the host immutable factory's return type.
        boolean reusable = immutableType != List.class && List.class.isAssignableFrom(immutableType)
                && immutableType.isInstance(original);
        List<?> rows = reusable ? cachedRows(original) : filterRows(original);
        if (rows == original) return state;
        // Always forward this emission's cursor, loading flags and other metadata.
        return construct(paging, new Object[]{
                field(state, "A00"), field(state, "A01"), field(state, "A03"),
                field(state, "A02"), field(state, "A04"), field(state, "A05"),
                rows, field(state, "A07"), field(state, "A08")});
    }

    private List<?> cachedRows(List<?> original) throws Exception {
        HomeRows recent = lastRows;
        if (recent != null && recent.source.get() == original) {
            List<?> hit = recent.filtered.get();
            if (hit != null) return hit;
        }
        HomeRows other = otherRows;
        if (other != null && other.source.get() == original) {
            List<?> hit = other.filtered.get();
            if (hit != null) return hit;
        }
        List<?> rows = extendRows(original, recent);
        if (rows == null) {
            rows = extendRows(original, other);
            if (rows == null) rows = filterRows(original);
            otherRows = recent;
        }
        lastRows = new HomeRows(original, rows);
        return rows;
    }

    // A page can be appended, reordered, refreshed or edited. Verify every
    // reference, including null placeholders, before skipping the old rows.
    private List<?> extendRows(List<?> original, HomeRows entry) throws Exception {
        if (entry == null) return null;
        List<?> source = entry.source.get();
        List<?> filtered = entry.filtered.get();
        if (source == null || filtered == null || source.isEmpty() || source.size() > original.size()) {
            return null;
        }
        Iterator<?> incoming = original.iterator();
        for (Object row : source) {
            if (incoming.next() != row) return null;
        }
        int start = source.size();
        if (start == original.size()) return filtered == source ? original : filtered;
        boolean changed = filtered != source;
        ArrayList<Object> suffix = null;
        int index = start;
        while (incoming.hasNext()) {
            Object row = incoming.next();
            Object next = feedRow.isInstance(row) ? filterRow(row) : row;
            if (!changed && next != row) {
                changed = true;
                if (index > start) {
                    suffix = new ArrayList<>(original.size() - start);
                    var kept = original.listIterator(start);
                    for (int i = start; i < index; i++) suffix.add(kept.next());
                }
            }
            if (changed && next != DROPPED) {
                if (suffix == null) suffix = new ArrayList<>(original.size() - start);
                suffix.add(next);
            }
            index++;
        }
        if (!changed) return original;
        if (suffix == null) return filtered;
        return appendRows(filtered, suffix);
    }

    private List<?> appendRows(List<?> prefix, ArrayList<Object> suffix) throws Exception {
        if (appendAll != null && appendAll.getDeclaringClass().isInstance(prefix)) {
            try {
                Object result = appendAll.invoke(prefix, suffix);
                if (result instanceof List<?> list && immutableType.isInstance(list)
                        && list.size() == prefix.size() + suffix.size()) return list;
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                // Rebuild with the verified immutable factory below.
            }
        }
        ArrayList<Object> merged = new ArrayList<>(prefix.size() + suffix.size());
        for (Object row : prefix) merged.add(row);
        merged.addAll(suffix);
        return (List<?>) immutable.invoke(null, merged);
    }

    private List<?> filterRows(List<?> original) throws Exception {
        ArrayList<Object> result = null;
        int index = 0;
        for (Object row : original) {
            Object filtered = feedRow.isInstance(row) ? filterRow(row) : row;
            if (filtered != row && result == null) result = copyPrefix(original, index);
            if (result != null && filtered != DROPPED) result.add(filtered);
            index++;
        }
        return result == null ? original : (List<?>) immutable.invoke(null, result);
    }

    private static ArrayList<Object> copyPrefix(List<?> original, int end) {
        ArrayList<Object> result = new ArrayList<>(original.size());
        if (end > 0) {
            var it = original.iterator();
            for (int i = 0; i < end; i++) result.add(it.next());
        }
        return result;
    }

    private Object filterRow(Object row) throws Exception {
        Object cached = rowMemo.get(row);
        if (cached != null) return cached;
        Object model = field(row, "A00");
        List<?> items = model == null ? null : (List<?>) field(model, "A08");
        if (items == null) return row;
        Object filtered = row;
        if ((homeS || homeT) && !items.isEmpty() && blockedItem(items.get(0), homeS, homeT)) {
            filtered = DROPPED;
        } else {
            List<?> clean = filterItems(items, null, true);
            if (clean != items) filtered = construct(feedRow, new Object[]{copyThread(model, clean)});
        }
        rowMemo.put(row, filtered);
        return filtered;
    }

    public Object replies(Object value, String openedId) throws Exception {
        if (!(value instanceof List<?> original) || (!replyS && !replyT)) return value;
        ArrayList<Object> result = null;
        int index = 0;
        for (Object row : original) {
            Object filtered = row;
            if (container.isInstance(row)) {
                Object model = field(row, "A00");
                List<?> items = model == null ? null : (List<?>) field(model, "A08");
                if (items == null) {
                    if (result != null) result.add(row);
                    index++;
                    continue;
                }
                Object position = field(row, "A01");
                List<?> clean = filterItems(items, openedId, openedId == null && Objects.equals(position, 0));
                if (clean != items) {
                    filtered = clean.isEmpty() ? DROPPED : construct(container, new Object[]{
                            copyThread(model, clean), position, field(row, "A02")});
                }
            }
            if (filtered != row && result == null) result = copyPrefix(original, index);
            if (result != null && filtered != DROPPED) result.add(filtered);
            index++;
        }
        return result == null ? value : result;
    }

    private List<?> filterItems(List<?> original, String openedId, boolean keepFirst) throws Exception {
        if (original == null || (!replyS && !replyT)) return original;
        ArrayList<Object> result = null;
        int index = 0;
        for (Object item : original) {
            if (keepFirst && index == 0) {
                index++;
                continue;
            }
            Object media = media(item);
            // Never inspect the caption of the opened post, even if its model is incomplete.
            boolean opened = openedId != null && media != null && openedId.equals(mediaId(media));
            if (!opened && blockedMedia(media, replyS, replyT)) {
                if (result == null) result = copyPrefix(original, index);
            } else if (result != null) {
                result.add(item);
            }
            index++;
        }
        return result == null ? original : result;
    }

    private Object copyThread(Object model, List<?> items) throws Exception {
        return construct(thread, new Object[]{
                field(model, "A00"), field(model, "A01"), field(model, "A02"),
                field(model, "A03"), field(model, "A04"), field(model, "A07"),
                field(model, "A06"), field(model, "A05"), items});
    }

    private Object media(Object item) throws Exception {
        Object value = field(item, "A04");
        return packedMedia.isInstance(value) ? field(value, "A00") : null;
    }

    private boolean blockedItem(Object item, boolean s, boolean t) throws Exception {
        return blockedMedia(media(item), s, t);
    }

    private boolean blockedMedia(Object media, boolean s, boolean t) throws Exception {
        if (media == null || (!s && !t)) return false;
        boolean cacheable = s == homeS && t == homeT;
        Boolean cached = cacheable ? blockedMemo.get(media) : null;
        if (cached != null) return cached;
        Object caption = call(media, "A33");
        CharSequence text = caption == null ? null : (CharSequence) call(caption, "Csa");
        boolean blocked = independentSwitches && s && t ? script.blocksEither(text) : script.blocks(text, s, t);
        if (cacheable) blockedMemo.put(media, blocked);
        return blocked;
    }

    /**
     * Reflection metadata lookups (getDeclaredField/getMethod/getDeclaredConstructors)
     * are expensive and this filter runs on the main-thread flow path for every feed
     * page; caching them is what keeps scrolling smooth. Keys embed the exact class,
     * so lookups keep the same semantics as the uncached getDeclaredField/getMethod
     * calls of the reference implementation.
     */
    private static final ConcurrentHashMap<Class<?>, ConcurrentHashMap<String, Field>> FIELD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, ConcurrentHashMap<String, Method>> METHOD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Constructor<?>> CTOR_CACHE = new ConcurrentHashMap<>();

    public static String mediaId(Object media) throws Exception {
        return media == null ? null : (String) field(field(media, "A04"), "AAb");
    }

    public static Object field(Object target, String name) throws Exception {
        if (target == null) return null;
        Class<?> type = target.getClass();
        var members = FIELD_CACHE.computeIfAbsent(type, ignored -> new ConcurrentHashMap<>());
        Field f = members.get(name);
        if (f == null) {
            try {
                f = type.getDeclaredField(name);
            } catch (NoSuchFieldException e) {
                throw new RuntimeException(e);
            }
            f.setAccessible(true);
            members.put(name, f);
        }
        return f.get(target);
    }

    private static Object call(Object target, String name) throws Exception {
        Class<?> type = target.getClass();
        var members = METHOD_CACHE.computeIfAbsent(type, ignored -> new ConcurrentHashMap<>());
        Method m = members.get(name);
        if (m == null) {
            try {
                m = type.getMethod(name);
            } catch (NoSuchMethodException e) {
                throw new RuntimeException(e);
            }
            m.setAccessible(true);
            members.put(name, m);
        }
        return m.invoke(target);
    }

    private static Object construct(Class<?> type, Object[] args) throws Exception {
        Constructor<?> c = CTOR_CACHE.get(type);
        if (c == null) {
            for (Constructor<?> candidate : type.getDeclaredConstructors()) {
                if (candidate.getParameterCount() == args.length) {
                    c = candidate;
                    break;
                }
            }
            if (c == null) throw new NoSuchMethodException(type.getName());
            c.setAccessible(true);
            CTOR_CACHE.put(type, c);
        }
        return c.newInstance(args);
    }
}
