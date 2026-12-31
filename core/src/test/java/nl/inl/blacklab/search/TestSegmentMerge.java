package nl.inl.blacklab.search;

import static org.junit.Assert.assertEquals;

import java.util.HashSet;
import java.util.List;

import org.apache.lucene.index.ReaderUtil;
import org.junit.Test;

import nl.inl.blacklab.testutil.TestIndex;

/**
 * Merging segments goes through our postings writer (terms, forward index) and the merge instance
 * of our stored fields reader (content store). The other test indexes are never merged, so these
 * paths are not exercised elsewhere.
 */
public class TestSegmentMerge {

    @Test
    public void searchesAndContentsSurviveMergingSegments() {
        try (var testIndex = TestIndex.getForceMerged()) {
            var index = testIndex.index();
            var leaves = index.reader().leaves();
            var segmentsWithTestDocs = new HashSet<Integer>();
            for (var i = 0; i < TestIndex.TEST_DATA.length; i++) {
                var docId = testIndex.getDocIdForDocNumber(i);
                segmentsWithTestDocs.add(ReaderUtil.subIndex(docId, leaves));
                assertEquals(TestIndex.TEST_DATA[i], DocUtil.contents(index, null, docId, null));
            }
            // The test index puts its documents in two segments; the merge must have joined them.
            // (The index metadata document is saved after the merge, into a segment of its own.)
            assertEquals(1, segmentsWithTestDocs.size());

            // Hits in documents that were in different segments before the merge
            assertEquals(List.of("brown [fox] jumps"), testIndex.findConc("'fox'"));
            assertEquals(List.of("the [Force] be"), testIndex.findConc("'force'"));
        }
    }
}
