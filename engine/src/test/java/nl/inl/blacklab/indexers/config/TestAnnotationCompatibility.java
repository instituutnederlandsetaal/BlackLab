package nl.inl.blacklab.indexers.config;

import java.io.File;
import java.nio.charset.StandardCharsets;

import org.apache.lucene.index.Term;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.TermQuery;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import nl.inl.blacklab.exceptions.InvalidInputFormatConfig;
import nl.inl.blacklab.forwardindex.AnnotationForwardIndex;
import nl.inl.blacklab.index.DocumentFormats;
import nl.inl.blacklab.index.IndexListener;
import nl.inl.blacklab.index.Indexer;
import nl.inl.blacklab.index.annotated.AnnotatedFieldWriter;
import nl.inl.blacklab.index.annotated.AnnotationSensitivities;
import nl.inl.blacklab.plugins.FileConverter;
import nl.inl.blacklab.search.BlackLab;
import nl.inl.blacklab.search.BlackLabIndex;
import nl.inl.blacklab.search.BlackLabIndexWriter;
import nl.inl.blacklab.search.indexmetadata.Annotation;
import nl.inl.blacklab.search.indexmetadata.AnnotatedFieldNameUtil;
import nl.inl.blacklab.search.indexmetadata.MatchSensitivity;
import nl.inl.util.UtilsForTesting;
import nl.inl.util.fileprocessor.FileReference;

import static org.junit.Assert.*;

public class TestAnnotationCompatibility {
    private UtilsForTesting.TestDir testDir;
    private File indexDir;

    @BeforeClass
    public static void initialize() {
        BlackLab.engine();
    }

    @Before
    public void setUp() {
        testDir = UtilsForTesting.createBlackLabTestDir("TestAnnotationCompatibility");
        indexDir = testDir.file();
    }

    @After
    public void tearDown() {
        testDir.close();
    }

    private ConfigInputFormat format(String name, boolean extra, boolean forwardIndex,
            AnnotationSensitivities sensitivity) {
        ConfigInputFormat config = new ConfigInputFormat(name);
        config.setDocumentPath("//doc");
        ConfigAnnotatedField contents = new ConfigAnnotatedField("contents");
        contents.setContainerPath(".");
        contents.setWordPath(".//w");
        ConfigAnnotation word = new ConfigAnnotation();
        word.setName("word");
        word.setValuePath(".");
        word.setSensitivity(sensitivity);
        contents.addAnnotation(word);
        if (extra) {
            ConfigAnnotation phonetic = new ConfigAnnotation();
            phonetic.setName("phonetic");
            phonetic.setValuePath("@ph");
            phonetic.setForwardIndex(forwardIndex);
            contents.addAnnotation(phonetic);
        }
        config.addAnnotatedField(contents);
        DocumentFormats.add(config);
        return config;
    }

    private static class CapturingListener extends IndexListener {
        Throwable error;

        @Override
        public synchronized boolean errorOccurred(Throwable e, String path, File file) {
            error = e;
            return false;
        }
    }

    private CapturingListener index(ConfigInputFormat config, boolean create, String word) throws Exception {
        BlackLabIndexWriter writer = BlackLab.openForWriting(indexDir, create, config);
        Indexer indexer = Indexer.create(writer, config.getName());
        try {
            CapturingListener listener = new CapturingListener();
            indexer.setListener(listener);
            String xml = "<doc><w ph='f'>" + word + "</w></doc>";
            indexer.index(FileReference.fromBytes("doc", xml.getBytes(StandardCharsets.UTF_8), null),
                    null, FileConverter.ExtraConverters.NONE);
            return listener;
        } finally {
            indexer.close();
        }
    }

    @Test
    public void rejectAddedForwardIndexAndKeepCorpusUsable() throws Exception {
        ConfigInputFormat original = format("compat-original", false, true, AnnotationSensitivities.ONLY_INSENSITIVE);
        ConfigInputFormat extended = format("compat-extended", true, true, AnnotationSensitivities.ONLY_INSENSITIVE);
        assertNull(index(original, true, "one").error);
        Throwable error = index(extended, false, "two").error;
        assertNotNull(error);
        assertTrue(error.toString(), error.toString().contains("contents%phonetic"));
        assertTrue(error.toString(), error.toString().contains("reindex"));
        assertNull(index(original, false, "three").error);
        try (BlackLabIndex index = BlackLab.open(indexDir)) {
            assertNull(index.annotatedField("contents").annotation("phonetic"));
            Annotation word = index.annotatedField("contents").annotation("word");
            AnnotationForwardIndex fi = index.forwardIndex(word);
            var searcher = new IndexSearcher(index.reader());
            for (String value: new String[] { "one", "three" }) {
                var hits = searcher.search(new TermQuery(new Term(
                        AnnotatedFieldNameUtil.luceneName("contents", "word", MatchSensitivity.INSENSITIVE), value)), 10);
                assertEquals(1, hits.totalHits.value());
                int[] tokens = fi.retrievePart(hits.scoreDocs[0].doc, 0, 1);
                assertEquals(value, fi.terms().get(tokens[0]));
            }
        }
    }

    @Test
    public void rejectRemovedForwardIndexAndChangedSensitivity() throws Exception {
        ConfigInputFormat original = format("compat-with-extra", true, true, AnnotationSensitivities.ONLY_INSENSITIVE);
        assertNull(index(original, true, "one").error);
        Throwable removed = index(format("compat-removed", false, true, AnnotationSensitivities.ONLY_INSENSITIVE),
                false, "two").error;
        assertNotNull(removed);
        assertTrue(removed.toString(), removed.toString().contains("contents%phonetic"));
        Throwable sensitivity = index(format("compat-sensitive", true, true, AnnotationSensitivities.SENSITIVE_AND_INSENSITIVE),
                false, "two").error;
        assertNotNull(sensitivity);
        assertTrue(sensitivity.toString(), sensitivity.toString().contains("contents%word"));
    }

    @Test
    public void allowNewAnnotationWithoutForwardIndexButNotEnablingItLater() throws Exception {
        assertNull(index(format("compat-base", false, true, AnnotationSensitivities.ONLY_INSENSITIVE), true, "one").error);
        assertNull(index(format("compat-no-fi", true, false, AnnotationSensitivities.ONLY_INSENSITIVE), false, "two").error);
        Throwable error = index(format("compat-fi", true, true, AnnotationSensitivities.ONLY_INSENSITIVE), false, "three").error;
        assertNotNull(error);
        assertTrue(error.toString(), error.toString().contains("contents%phonetic"));
    }

    @Test
    public void rejectNewForwardIndexInSameIndexingSession() throws Exception {
        ConfigInputFormat config = format("compat-same-session", false, true, AnnotationSensitivities.ONLY_INSENSITIVE);
        BlackLabIndexWriter writer = BlackLab.openForWriting(indexDir, true, config);
        Indexer indexer = Indexer.create(writer, config.getName());
        try {
            CapturingListener listener = new CapturingListener();
            indexer.setListener(listener);
            indexer.index(FileReference.fromBytes("doc", "<doc><w>one</w></doc>".getBytes(StandardCharsets.UTF_8), null),
                    null, FileConverter.ExtraConverters.NONE);
            assertNull(listener.error);
            assertEquals(1, listener.getDocsDone());

            AnnotatedFieldWriter field = new AnnotatedFieldWriter(null, "contents", "word",
                    AnnotationSensitivities.ONLY_INSENSITIVE, false, false, null);
            field.addAnnotation("phonetic", AnnotationSensitivities.ONLY_INSENSITIVE, false, true);
            InvalidInputFormatConfig error = assertThrows(InvalidInputFormatConfig.class,
                    () -> writer.metadata().registerAnnotatedField(field));
            assertTrue(error.getMessage().contains("contents%phonetic"));
            assertNull(writer.metadata().annotatedField("contents").annotation("phonetic"));
        } finally {
            indexer.close();
        }
    }
}
