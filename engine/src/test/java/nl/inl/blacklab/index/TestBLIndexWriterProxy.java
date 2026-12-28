package nl.inl.blacklab.index;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.List;

import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.junit.Test;

import nl.inl.blacklab.analysis.BLNonTokenizingAnalyzer;
import nl.inl.blacklab.search.BlackLabIndexWriter;
import nl.inl.blacklab.search.BlackLabIndexWriter.IfDocumentExists;
import nl.inl.blacklab.search.indexmetadata.IndexMetadataWriter;
import nl.inl.blacklab.search.indexmetadata.MetadataField;
import nl.inl.blacklab.search.indexmetadata.MetadataFieldsWriter;

public class TestBLIndexWriterProxy {
    @Test
    public void upsertFindsExistingPidWithCaseAndAccents() throws IOException {
        try (var directory = new ByteBuffersDirectory(); var analyzer = new BLNonTokenizingAnalyzer()) {
            try (var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
                proxy(writer, IfDocumentExists.UPSERT).addDocuments(List.of(document("D\u00f3c-123", "old")));
            }
            try (var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
                proxy(writer, IfDocumentExists.UPSERT).addDocuments(List.of(document("D\u00f3c-123", "updated")));
                assertSingleDocument(writer, "doc-123", "updated");
            }
        }
    }

    @Test
    public void upsertReplacesExistingPidInMixedBatch() throws IOException {
        try (var directory = new ByteBuffersDirectory(); var analyzer = new BLNonTokenizingAnalyzer();
                var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
            var proxy = proxy(writer, IfDocumentExists.UPSERT);
            proxy.addDocuments(List.of(document("existing", "old")));
            proxy.addDocuments(List.of(document("existing", "updated"), document("new", "added")));
            assertSingleDocument(writer, "existing", "updated");
            assertSingleDocument(writer, "new", "added");
        }
    }

    @Test
    public void skippedBatchDoesNotReserveNewPid() throws IOException {
        try (var directory = new ByteBuffersDirectory(); var analyzer = new BLNonTokenizingAnalyzer();
                var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
            var proxy = proxy(writer, IfDocumentExists.SKIP);
            proxy.addDocuments(List.of(document("existing", "old")));
            proxy.addDocuments(List.of(document("existing", "updated"), document("new", "skipped")));
            proxy.addDocuments(List.of(document("new", "added")));
            assertSingleDocument(writer, "existing", "old");
            assertSingleDocument(writer, "new", "added");
        }
    }

    private static BLIndexWriterProxy proxy(IndexWriter writer, IfDocumentExists policy) {
        var index = mock(BlackLabIndexWriter.class);
        var metadata = mock(IndexMetadataWriter.class);
        var fields = mock(MetadataFieldsWriter.class);
        var pidField = mock(MetadataField.class);
        when(index.metadata()).thenReturn(metadata);
        when(index.getIfDocumentExists()).thenReturn(policy);
        when(metadata.metadataFields()).thenReturn(fields);
        when(fields.pidField()).thenReturn(pidField);
        when(pidField.name()).thenReturn("pid");
        return new BLIndexWriterProxy(writer, index);
    }

    private static BLInputDocument document(String pid, String version) {
        var doc = new BLInputDocument(BLInputDocument.DocType.DOCUMENT);
        doc.addTextualMetadataField("pid", pid, BLFieldType.METADATA_UNTOKENIZED);
        doc.addStoredField("version", version);
        return doc;
    }

    private static void assertSingleDocument(IndexWriter writer, String pidTerm, String version) throws IOException {
        try (var reader = DirectoryReader.open(writer)) {
            var hits = new IndexSearcher(reader).search(new TermQuery(new Term("pid", pidTerm)), 2);
            assertEquals("Live documents for " + pidTerm, 1, hits.scoreDocs.length);
            assertEquals(version, reader.storedFields().document(hits.scoreDocs[0].doc).get("version"));
        }
    }
}
