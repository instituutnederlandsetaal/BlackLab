package nl.inl.util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Generic manager for caching and managing resources that may be expensive to instantiate.
 *
 * Instantiation and finalization are configurable via function arguments.
 * Resources are cached and managed until removed by age or count limits.
 * Objects are created outside the cache lock, so slow creation of one object doesn't block
 * acquiring other objects; concurrent requests for the same key wait for a single creation.
 *
 * @param <T> type of object being cached, e.g. a zip file handle
 * @param <P> type of parameter used to identify/create the object, e.g. a path to the zip file
 */
public class ObjectCache<T, P> {

    /** How to create a new object given its identity */
    private final Function<P, T> creator;

    /** How to finalize an object when removed from cache (default does nothing) */
    private final Consumer<T> finalizer;

    /** If object hasn't been accessed for this amount of time, remove it from the cache */
    private long maxAgeMs;

    /** If cache exceeds this size, remove older objects */
    private int maxCacheSize;

    /** The cache */
    private final Map<P, Handle> openHandles = new LinkedHashMap<>();

    public ObjectCache(Function<P, T> creator, int maxCacheSize, int maxAgeSec) {
        this(creator, (T obj) -> {
            // Default finalizer does nothing
        }, maxCacheSize, maxAgeSec);
    }

    public ObjectCache(Function<P, T> creator, Consumer<T> finalizer, int maxCacheSize, int maxAgeSec) {
        this.creator = creator;
        this.finalizer = finalizer;
        this.setMaxAgeSec(maxAgeSec);
        this.setMaxCacheSize(maxCacheSize);
    }

    public void setMaxAgeSec(long maxAgeSec) {
        this.maxAgeMs = maxAgeSec * 1000L;
    }

    public void setMaxCacheSize(int maxCacheSize) {
        this.maxCacheSize = maxCacheSize;
    }

    private class Handle implements Comparable<Handle> {
        public final P key;
        public final CompletableFuture<T> object = new CompletableFuture<>();
        public long lastUsed;
        public int acquisitionCount = 0;

        public Handle(P key) {
            this.key = key;
            this.lastUsed = System.currentTimeMillis();
        }

        @Override
        public int compareTo(Handle o) {
            return Long.compare(lastUsed, o.lastUsed);
        }

        public void markUsed() {
            lastUsed = System.currentTimeMillis();
        }

        public long timeSinceLastUsed() {
            return System.currentTimeMillis() - lastUsed;
        }

        /** Is this the handle for the given object? Only true if the object was created successfully. */
        public boolean holds(T obj) {
            return object.isDone() && !object.isCompletedExceptionally() && object.getNow(null) == obj;
        }

        public void finalizeHandle() {
            // Handles that are not acquired have always finished loading (failed loads are removed right away)
            finalizer.accept(object.getNow(null));
        }
    }

    /** Acquire a handle for the given parameter, creating and caching if needed. */
    public T acquire(P param) {
        Handle h;
        boolean mustCreate = false;
        synchronized (openHandles) {
            h = openHandles.get(param);
            if (h == null) {
                h = new Handle(param);
                openHandles.put(param, h);
                mustCreate = true;
            }
            h.markUsed();
            h.acquisitionCount++; // also protects the handle from eviction while it's being created
            removeEntriesIfRequired();
        }
        if (mustCreate) {
            try {
                h.object.complete(creator.apply(param));
            } catch (RuntimeException | Error e) {
                synchronized (openHandles) {
                    openHandles.remove(param, h); // don't cache failures; next acquire will try again
                }
                h.object.completeExceptionally(e);
                throw e;
            }
        }
        try {
            return h.object.join();
        } catch (CompletionException e) {
            // Another thread failed to create this object; rethrow the original exception
            if (e.getCause() instanceof RuntimeException re)
                throw re;
            if (e.getCause() instanceof Error err)
                throw err;
            throw e;
        }
    }

    /** Release a handle. Decrement acquisition count. */
    public void releaseObject(T object) {
        synchronized (openHandles) {
            for (Handle h : openHandles.values()) {
                if (h.holds(object)) {
                    if (h.acquisitionCount > 0) {
                        h.acquisitionCount--;
                    }
                    break;
                }
            }
            removeEntriesIfRequired();
        }
    }

    /** Close all cached handles that are not acquired. */
    public void closeAll() {
        synchronized (openHandles) {
            Iterator<Handle> it = openHandles.values().iterator();
            while (it.hasNext()) {
                Handle h = it.next();
                if (h.acquisitionCount == 0) {
                    h.finalizeHandle();
                    it.remove();
                }
            }
        }
    }

    /** Remove old or excess handles from cache, but only if not acquired. */
    private void removeEntriesIfRequired() {
        List<Handle> handles = new ArrayList<>(openHandles.values());
        for (Handle h: handles) {
            if (h.acquisitionCount == 0 && h.timeSinceLastUsed() > maxAgeMs) {
                openHandles.remove(h.key);
                h.finalizeHandle();
            }
        }
        // Remove least recently used handles if over max, but only those not acquired
        handles = new ArrayList<>(openHandles.values());
            handles.sort(Comparator.naturalOrder());
        int removable = openHandles.size() - maxCacheSize;
        Iterator<Handle> cacheIt = handles.iterator();
        while (removable > 0 && cacheIt.hasNext()) {
            Handle h = cacheIt.next();
            if (h.acquisitionCount == 0) {
                openHandles.remove(h.key);
                h.finalizeHandle();
                removable--;
            }
        }
    }
}
