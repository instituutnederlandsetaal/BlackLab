package nl.inl.blacklab.server.config;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TestBLSConfigPerformance {

    @Test
    public void testMaxIndexIdleTimeSecDefaultsToOneHourAndCanBeConfigured() {
        BLSConfigPerformance config = new BLSConfigPerformance();

        assertEquals(3600, config.getMaxIndexIdleTimeSec());

        config.setMaxIndexIdleTimeSec(120);
        assertEquals(120, config.getMaxIndexIdleTimeSec());
    }
}
