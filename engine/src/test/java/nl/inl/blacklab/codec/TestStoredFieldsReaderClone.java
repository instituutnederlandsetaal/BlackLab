package nl.inl.blacklab.codec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.apache.lucene.index.LeafReader;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;

import nl.inl.blacklab.testutil.TestIndex;

public class TestStoredFieldsReaderClone {

    private static final Path PROC_MAPS = Path.of("/proc/self/maps");

    private static long numberOfMemoryMappings() throws IOException {
        try (Stream<String> lines = Files.lines(PROC_MAPS)) {
            return lines.count();
        }
    }

    /** Lucene clones the stored fields reader for every storedFields() call and never closes
     *  the clones, so cloning must not open (memory-map) the content store files again. */
    @Test
    public void testCloneDoesNotLeakMemoryMappings() throws IOException {
        Assume.assumeTrue(Files.isReadable(PROC_MAPS));
        LeafReader reader = TestIndex.get().index().reader().leaves().get(0).reader();
        reader.storedFields().document(0);
        long before = numberOfMemoryMappings();
        for (int i = 0; i < 2000; i++)
            reader.storedFields().document(0);
        long added = numberOfMemoryMappings() - before;
        Assert.assertTrue("Memory mappings grew by " + added, added < 500);
    }
}
