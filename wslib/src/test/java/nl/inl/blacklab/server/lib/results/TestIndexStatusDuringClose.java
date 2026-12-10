package nl.inl.blacklab.server.lib.results;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.FSDirectory;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import nl.inl.blacklab.index.DocumentFormats;
import nl.inl.blacklab.index.IndexListener;
import nl.inl.blacklab.index.Indexer;
import nl.inl.blacklab.index.InputFormat;
import nl.inl.blacklab.search.BlackLabEngine;
import nl.inl.blacklab.search.BlackLabIndex;
import nl.inl.blacklab.search.BlackLabIndexWriter;
import nl.inl.blacklab.search.indexmetadata.IndexMetadataWriter;
import nl.inl.blacklab.server.index.Index;
import nl.inl.blacklab.server.search.SearchManager;

public class TestIndexStatusDuringClose {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void statusRemainsResponsiveUntilIndexerHasClosed() throws Exception {
        File dir = temp.newFolder();
        try (FSDirectory directory = FSDirectory.open(dir.toPath());
                IndexWriter writer = new IndexWriter(directory, new IndexWriterConfig(new StandardAnalyzer()))) {
            writer.commit();
        }

        String format = "test-status-during-close";
        DocumentFormats.add(format, mock(InputFormat.class));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch closing = new CountDownLatch(1);
        CountDownLatch closeWriter = new CountDownLatch(1);
        CountDownLatch writerClosed = new CountDownLatch(1);
        CountDownLatch finishClosing = new CountDownLatch(1);
        try {
            IndexMetadataWriter metadata = mock(IndexMetadataWriter.class);
            when(metadata.documentFormat()).thenReturn(format);
            BlackLabIndexWriter writer = mock(BlackLabIndexWriter.class);
            when(writer.metadata()).thenReturn(metadata);
            AtomicBoolean writerOpen = new AtomicBoolean(true);
            when(writer.isOpen()).thenAnswer(invocation -> writerOpen.get());
            doAnswer(invocation -> {
                closing.countDown();
                if (!closeWriter.await(10, TimeUnit.SECONDS))
                    throw new AssertionError("Timed out waiting to close writer");
                writerOpen.set(false);
                writerClosed.countDown();
                if (!finishClosing.await(10, TimeUnit.SECONDS))
                    throw new AssertionError("Timed out waiting to finish closing");
                return null;
            }).when(writer).close();

            BlackLabIndex searchIndex = mock(BlackLabIndex.class);
            when(searchIndex.isEmpty()).thenReturn(false);
            when(searchIndex.metadata()).thenReturn(metadata);
            BlackLabEngine engine = mock(BlackLabEngine.class);
            when(engine.openForWriting(eq(dir), eq(false))).thenReturn(writer);
            when(engine.open(dir)).thenReturn(searchIndex);
            SearchManager searchManager = mock(SearchManager.class);
            when(searchManager.blackLabInstance()).thenReturn(engine);
            Index index = new Index("test", dir, searchManager);
            Indexer indexer = index.createIndexer();
            IndexListener listener = new IndexListener();
            listener.fileDone("file");
            listener.documentDone("doc");
            listener.tokensDone(42);
            indexer.setListener(listener);

            assertEquals(Index.IndexStatus.INDEXING, index.getStatus());
            writerOpen.set(false);
            assertFalse(indexer.isOpen());
            writerOpen.set(true);
            Future<?> close = executor.submit(indexer::close);
            assertTrue(closing.await(10, TimeUnit.SECONDS));

            ResultIndexStatus result = executor.submit(() -> WebserviceOperations.resultIndexStatus(index))
                    .get(5, TimeUnit.SECONDS);
            assertEquals(Index.IndexStatus.INDEXING, result.getIndexStatus());
            assertSame(metadata, result.getMetadata());
            assertEquals(1, result.getFiles());
            assertEquals(1, result.getDocs());
            assertEquals(42, result.getTokens());

            closeWriter.countDown();
            assertTrue(writerClosed.await(10, TimeUnit.SECONDS));
            result = executor.submit(() -> WebserviceOperations.resultIndexStatus(index)).get(5, TimeUnit.SECONDS);
            assertEquals(Index.IndexStatus.INDEXING, result.getIndexStatus());
            assertSame(metadata, result.getMetadata());
            assertEquals(1, result.getFiles());
            assertEquals(1, result.getDocs());
            assertEquals(42, result.getTokens());
            assertTrue(indexer.isOpen());
            assertFalse(close.isDone());

            finishClosing.countDown();
            close.get(10, TimeUnit.SECONDS);
            assertFalse(indexer.isOpen());
            assertEquals(Index.IndexStatus.AVAILABLE, index.getStatus());
        } finally {
            closeWriter.countDown();
            finishClosing.countDown();
            executor.shutdownNow();
            DocumentFormats.remove(format);
        }
    }
}
