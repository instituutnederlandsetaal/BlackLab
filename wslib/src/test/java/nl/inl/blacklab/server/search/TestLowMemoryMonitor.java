package nl.inl.blacklab.server.search;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.List;

import org.junit.Test;

public class TestLowMemoryMonitor {
    @Test
    public void detectsHighPostCollectionUsageOnlyAfterNewCollection() {
        MemoryPoolMXBean pool = mock(MemoryPoolMXBean.class);
        when(pool.getType()).thenReturn(MemoryType.HEAP);
        when(pool.isUsageThresholdSupported()).thenReturn(true);
        when(pool.isCollectionUsageThresholdSupported()).thenReturn(true);
        when(pool.getName()).thenReturn("old");
        GarbageCollectorMXBean collector = mock(GarbageCollectorMXBean.class);
        when(collector.getMemoryPoolNames()).thenReturn(new String[] { "old" });
        when(collector.getCollectionCount()).thenReturn(0L, 0L, 1L, 1L, 2L, 3L, 4L);
        when(pool.getCollectionUsage()).thenReturn(
                new MemoryUsage(0, 900, 1000, 1000),
                new MemoryUsage(0, 899, 1000, 1000),
                new MemoryUsage(0, 900, 1000, -1),
                new MemoryUsage(0, 900, 1000, 1000));
        LowMemoryMonitor monitor = new LowMemoryMonitor(List.of(pool), List.of(collector));

        assertFalse(monitor.isLowMemoryAfterCollection());
        assertFalse(monitor.isUnderPressure());
        assertTrue(monitor.isLowMemoryAfterCollection());
        assertTrue(monitor.isUnderPressure());
        assertFalse(monitor.isLowMemoryAfterCollection());
        assertTrue(monitor.isUnderPressure());
        assertFalse(monitor.isLowMemoryAfterCollection());
        assertFalse(monitor.isUnderPressure());
        assertFalse(monitor.isLowMemoryAfterCollection());
        assertTrue(monitor.isLowMemoryAfterCollection());
    }

    @Test
    public void ignoresUnsupportedPoolsAndUnrelatedCollections() {
        MemoryPoolMXBean pool = mock(MemoryPoolMXBean.class);
        when(pool.getType()).thenReturn(MemoryType.HEAP);
        when(pool.isUsageThresholdSupported()).thenReturn(true);
        when(pool.isCollectionUsageThresholdSupported()).thenReturn(true);
        when(pool.getName()).thenReturn("old");
        GarbageCollectorMXBean collector = mock(GarbageCollectorMXBean.class);
        when(collector.getMemoryPoolNames()).thenReturn(new String[] { "young" });
        when(collector.getCollectionCount()).thenReturn(0L, 1L);
        LowMemoryMonitor monitor = new LowMemoryMonitor(List.of(pool), List.of(collector));
        assertFalse(monitor.isLowMemoryAfterCollection());

        when(pool.isCollectionUsageThresholdSupported()).thenReturn(false);
        when(collector.getCollectionCount()).thenReturn(0L, 1L);
        monitor = new LowMemoryMonitor(List.of(pool), List.of(collector));
        assertFalse(monitor.isLowMemoryAfterCollection());
    }

    @Test
    public void monitorsCollectionUsageWithoutOrdinaryThresholdSupport() {
        MemoryPoolMXBean pool = mock(MemoryPoolMXBean.class);
        when(pool.getType()).thenReturn(MemoryType.HEAP);
        when(pool.isCollectionUsageThresholdSupported()).thenReturn(true);
        when(pool.getName()).thenReturn("old");
        when(pool.getCollectionUsage()).thenReturn(new MemoryUsage(0, 900, 1000, 1000));
        GarbageCollectorMXBean collector = mock(GarbageCollectorMXBean.class);
        when(collector.getMemoryPoolNames()).thenReturn(new String[] { "old" });
        when(collector.getCollectionCount()).thenReturn(0L, 1L);
        LowMemoryMonitor monitor = new LowMemoryMonitor(List.of(pool), List.of(collector));
        assertTrue(monitor.isLowMemoryAfterCollection());
    }
}
