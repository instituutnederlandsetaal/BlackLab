package nl.inl.blacklab.server.search;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Detects high heap occupancy after a collection, rather than transient allocation before GC.
 * The JVM owns these beans; this monitor does not change their global thresholds.
 */
class LowMemoryMonitor {
    private static final double MAX_OCCUPANCY = 0.90;

    private final List<MemoryPoolMXBean> pools;
    private final List<GarbageCollectorMXBean> collectors;
    private final long[] collectionCounts;
    private final Map<MemoryPoolMXBean, Boolean> pressureByPool = new HashMap<>();

    LowMemoryMonitor() {
        this(ManagementFactory.getMemoryPoolMXBeans(), ManagementFactory.getGarbageCollectorMXBeans());
    }

    LowMemoryMonitor(List<MemoryPoolMXBean> pools, List<GarbageCollectorMXBean> collectors) {
        this.pools = pools.stream()
                .filter(p -> p.getType() == MemoryType.HEAP && p.isCollectionUsageThresholdSupported())
                .toList();
        this.collectors = collectors;
        collectionCounts = new long[collectors.size()];
        for (int i = 0; i < collectors.size(); i++)
            collectionCounts[i] = collectors.get(i).getCollectionCount();
    }

    boolean isLowMemoryAfterCollection() {
        boolean lowMemory = false;
        for (int i = 0; i < collectors.size(); i++) {
            GarbageCollectorMXBean collector = collectors.get(i);
            long count = collector.getCollectionCount();
            long previousCount = collectionCounts[i];
            collectionCounts[i] = count;
            if (count < 0 || previousCount < 0 || count <= previousCount)
                continue;
            List<String> collectedPools = Arrays.asList(collector.getMemoryPoolNames());
            for (MemoryPoolMXBean pool : pools) {
                if (!collectedPools.contains(pool.getName()))
                    continue;
                MemoryUsage usage = pool.getCollectionUsage();
                if (usage != null && usage.getMax() > 0) {
                    boolean poolUnderPressure = usage.getUsed() >= usage.getMax() * MAX_OCCUPANCY;
                    pressureByPool.put(pool, poolUnderPressure);
                    lowMemory |= poolUnderPressure;
                }
            }
        }
        return lowMemory;
    }

    boolean isUnderPressure() {
        return pressureByPool.containsValue(true);
    }
}
