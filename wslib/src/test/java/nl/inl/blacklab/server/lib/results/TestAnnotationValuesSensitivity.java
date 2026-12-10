package nl.inl.blacklab.server.lib.results;

import java.io.IOException;
import java.util.Map;

import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;

import nl.inl.blacklab.codec.blacklab60.BlackLab60Codec;
import nl.inl.blacklab.search.BlackLabIndex;
import nl.inl.blacklab.search.indexmetadata.Annotation;
import nl.inl.blacklab.search.indexmetadata.AnnotatedField;
import nl.inl.blacklab.search.indexmetadata.AnnotationSensitivity;
import nl.inl.blacklab.search.indexmetadata.FreqListCache;
import nl.inl.blacklab.search.indexmetadata.MatchSensitivity;
import nl.inl.blacklab.search.results.hitresults.ContextSize;
import nl.inl.blacklab.search.results.hitresults.HitResults;
import nl.inl.blacklab.server.exceptions.BadRequest;
import nl.inl.blacklab.server.lib.requests.RequestOldCollocations;

public class TestAnnotationValuesSensitivity {
    @Test
    public void testOldCollocationsUseRequestedSensitivity() {
        Annotation annotation = annotation("contents%word");
        AnnotatedField field = Mockito.mock(AnnotatedField.class);
        Mockito.when(field.mainAnnotation()).thenReturn(annotation);
        HitResults hits = Mockito.mock(HitResults.class);
        Mockito.when(hits.field()).thenReturn(field);
        RequestOldCollocations request = new RequestOldCollocations(null, ContextSize.ZERO,
                MatchSensitivity.CASE_INSENSITIVE);
        WebserviceOperations.getCollocations(request, hits);
        Mockito.verify(hits).collocations(annotation, ContextSize.ZERO, MatchSensitivity.CASE_INSENSITIVE, true);
        BadRequest error = Assert.assertThrows(BadRequest.class, () -> WebserviceOperations.getCollocations(
                new RequestOldCollocations(null, ContextSize.ZERO, MatchSensitivity.DIACRITICS_INSENSITIVE), hits));
        Assert.assertEquals("SENSITIVITY_NOT_FOUND", error.getBlsErrorCode());
    }

    @Test
    public void testValuesAndCachePerFieldAndSensitivity() throws IOException {
        try (Directory directory = new ByteBuffersDirectory()) {
            try (IndexWriter writer = new IndexWriter(directory,
                    new IndexWriterConfig(new StandardAnalyzer()).setCodec(new BlackLab60Codec()))) {
                Document doc = new Document();
                doc.add(new StringField("contents%word@s", "Hét", Field.Store.NO));
                doc.add(new StringField("contents%word@i", "het", Field.Store.NO));
                doc.add(new StringField("contents%word@ci", "hét", Field.Store.NO));
                doc.add(new StringField("other%word@s", "Other", Field.Store.NO));
                writer.addDocument(doc);
            }
            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                BlackLabIndex index = Mockito.mock(BlackLabIndex.class);
                Mockito.when(index.reader()).thenReturn(reader);
                Mockito.when(index.freqListCache()).thenReturn(new FreqListCache());
                Annotation word = annotation("contents%word");
                Annotation other = annotation("other%word");

                Assert.assertEquals(Map.of("het", 1L), values(index, word, null));
                Assert.assertEquals(Map.of("Hét", 1L), values(index, word, MatchSensitivity.SENSITIVE));
                Assert.assertEquals(Map.of("hét", 1L), values(index, word, MatchSensitivity.CASE_INSENSITIVE));
                Assert.assertEquals(Map.of("Other", 1L), values(index, other, MatchSensitivity.SENSITIVE));
                Assert.assertEquals(Map.of("het", 1L), values(index, word, MatchSensitivity.INSENSITIVE));
                BadRequest error = Assert.assertThrows(BadRequest.class,
                        () -> values(index, word, MatchSensitivity.DIACRITICS_INSENSITIVE));
                Assert.assertEquals("SENSITIVITY_NOT_FOUND", error.getBlsErrorCode());

                Mockito.when(word.hasSensitivity(MatchSensitivity.INSENSITIVE)).thenReturn(false);
                Assert.assertEquals(Map.of("Hét", 1L), values(index, word, null));
            }
        }
    }

    private static Annotation annotation(String field) {
        Annotation annotation = Mockito.mock(Annotation.class);
        Mockito.when(annotation.name()).thenReturn("word");
        for (MatchSensitivity sensitivity : new MatchSensitivity[] {
                MatchSensitivity.SENSITIVE, MatchSensitivity.INSENSITIVE, MatchSensitivity.CASE_INSENSITIVE }) {
            AnnotationSensitivity alternative = Mockito.mock(AnnotationSensitivity.class);
            Mockito.when(alternative.luceneField()).thenReturn(field + "@" + sensitivity.luceneFieldSuffix());
            Mockito.when(annotation.hasSensitivity(sensitivity)).thenReturn(true);
            Mockito.when(annotation.sensitivity(sensitivity)).thenReturn(alternative);
        }
        return annotation;
    }

    private static Map<String, Long> values(BlackLabIndex index, Annotation annotation, MatchSensitivity sensitivity) {
        return WebserviceOperations.getAnnotationValues(index, annotation, 100, sensitivity).getValues();
    }
}
