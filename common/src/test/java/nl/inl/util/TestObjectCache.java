package nl.inl.util;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Assert;
import org.junit.Test;

public class TestObjectCache {

    @Test(timeout = 10_000)
    public void testSlowCreationDoesNotBlockOtherKeys() throws Exception {
        CountDownLatch slowStarted = new CountDownLatch(1);
        CountDownLatch releaseSlow = new CountDownLatch(1);
        ObjectCache<String, String> cache = new ObjectCache<>(key -> {
            if (key.equals("slow")) {
                slowStarted.countDown();
                try {
                    releaseSlow.await();
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }
            return "value-" + key;
        }, 10, 600);

        CompletableFuture<String> slow = CompletableFuture.supplyAsync(() -> cache.acquire("slow"));
        Assert.assertTrue(slowStarted.await(5, TimeUnit.SECONDS));
        // Must not wait for the slow creation of a different key
        Assert.assertEquals("value-fast", cache.acquire("fast"));
        releaseSlow.countDown();
        Assert.assertEquals("value-slow", slow.get());
    }

    @Test(timeout = 10_000)
    public void testConcurrentAcquireOfSameKeyCreatesOnce() throws Exception {
        AtomicInteger creations = new AtomicInteger();
        CountDownLatch creating = new CountDownLatch(1);
        CountDownLatch releaseCreation = new CountDownLatch(1);
        ObjectCache<String, String> cache = new ObjectCache<>(key -> {
            creations.incrementAndGet();
            creating.countDown();
            try {
                releaseCreation.await();
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
            return "value-" + key;
        }, 10, 600);

        CompletableFuture<String> first = CompletableFuture.supplyAsync(() -> cache.acquire("key"));
        Assert.assertTrue(creating.await(5, TimeUnit.SECONDS));
        CompletableFuture<String> second = CompletableFuture.supplyAsync(() -> cache.acquire("key"));
        releaseCreation.countDown();
        Assert.assertSame(first.get(), second.get());
        Assert.assertEquals(1, creations.get());
    }

    @Test
    public void testFailedCreationIsNotCached() {
        AtomicInteger attempts = new AtomicInteger();
        ObjectCache<String, String> cache = new ObjectCache<>(key -> {
            if (attempts.incrementAndGet() == 1)
                throw new IllegalStateException("first attempt fails");
            return "value-" + key;
        }, 10, 600);

        Assert.assertThrows(IllegalStateException.class, () -> cache.acquire("key"));
        Assert.assertEquals("value-key", cache.acquire("key"));
    }
}
