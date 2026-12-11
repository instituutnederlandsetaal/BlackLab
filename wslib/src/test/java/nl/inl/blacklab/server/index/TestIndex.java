package nl.inl.blacklab.server.index;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TestIndex {

    @Test
    public void testIdleTimeThreshold() {
        assertFalse(Index.hasBeenIdle(1000, 1000, 1999));
        assertTrue(Index.hasBeenIdle(1000, 1000, 2000));
    }
}
