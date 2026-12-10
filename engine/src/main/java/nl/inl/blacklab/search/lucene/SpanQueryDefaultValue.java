package nl.inl.blacklab.search.lucene;

import java.io.IOException;
import java.util.Objects;

import org.apache.lucene.index.IndexReader;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.ScoreMode;

/**
 * Returns either the leading edge or trailing edge of the specified query.
 *
 * E.g. for left-to-right languages, the leading edge is the left edge
 * and the trailing edge is the right edge.
 *
 * Note that the results of this query are zero-length spans.
 */
public class SpanQueryDefaultValue extends BLSpanQuery {

    private final String luceneField;

    public SpanQueryDefaultValue(Context context, String luceneField) {
        super(context);
        this.guarantees = SpanGuarantees.NONE;
        this.luceneField = luceneField;
    }

    @Override
    public BLSpanQuery rewrite(IndexSearcher searcher) throws IOException {
        return SpanQueryAnyToken.anyNGram(context, luceneField);
    }

    @Override
    public BLSpanWeight createWeight(IndexSearcher searcher, ScoreMode scoreMode, float boost) throws IOException {
        throw new IllegalStateException("SpanQueryDefaultValue must not occur here (should have been replaced)");
    }

    @Override
    public String toString(String field) {
        return "DEFVAL()";
    }

    @Override
    public long reverseMatchingCost(IndexReader reader) {
        return 0;
    }

    @Override
    public int forwardMatchingCost() {
        return 0;
    }

    @Override
    public String getRealField() {
        return luceneField;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass())
            return false;
        SpanQueryDefaultValue that = (SpanQueryDefaultValue) o;
        return Objects.equals(luceneField, that.luceneField);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(luceneField);
    }

    @Override
    public void visit(QueryVisitor visitor) {
        // nothing to do
    }
}
