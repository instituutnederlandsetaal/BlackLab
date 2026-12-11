package nl.inl.blacklab.search.results.docs;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.stream.StreamSupport;

import org.apache.lucene.index.DocValues;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.NumericDocValues;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreMode;
import org.apache.lucene.search.Scorer;
import org.apache.lucene.search.SimpleCollector;
import org.apache.lucene.search.Weight;
import org.apache.lucene.search.join.QueryBitSetProducer;
import org.apache.lucene.search.join.ToParentBlockJoinQuery;
import org.apache.lucene.util.Bits;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

import nl.inl.blacklab.Constants;
import nl.inl.blacklab.exceptions.BlackLabException;
import nl.inl.blacklab.exceptions.InterruptedSearch;
import nl.inl.blacklab.exceptions.InvalidIndex;
import nl.inl.blacklab.index.BLInputDocument;
import nl.inl.blacklab.mocks.MockBlackLabIndex;
import nl.inl.blacklab.resultproperty.DocProperty;
import nl.inl.blacklab.resultproperty.DocPropertyAnnotatedFieldLength;
import nl.inl.blacklab.resultproperty.HitProperty;
import nl.inl.blacklab.resultproperty.HitPropertyDoc;
import nl.inl.blacklab.resultproperty.PropContext;
import nl.inl.blacklab.resultproperty.PropertyValue;
import nl.inl.blacklab.resultproperty.PropertyValueDoc;
import nl.inl.blacklab.resultproperty.PropertyValueInt;
import nl.inl.blacklab.search.BlackLabIndex;
import nl.inl.blacklab.search.indexmetadata.AnnotatedField;
import nl.inl.blacklab.search.lucene.MatchInfoDefs;
import nl.inl.blacklab.search.results.CorpusSize;
import nl.inl.blacklab.search.results.ResultGroups;
import nl.inl.blacklab.search.results.ResultsList;
import nl.inl.blacklab.search.results.SampleParameters;
import nl.inl.blacklab.search.results.WindowStats;
import nl.inl.blacklab.search.results.hitresults.HitResults;
import nl.inl.blacklab.search.results.hits.EphemeralHit;
import nl.inl.blacklab.search.results.hits.Hits;
import nl.inl.blacklab.search.results.hits.HitsMutable;
import nl.inl.blacklab.search.results.stats.ResultsStats;
import nl.inl.blacklab.search.results.stats.ResultsStatsPassive;

/**
 * A list of DocResult objects (document-level query results).
 *
 * This class is thread-safe.
 */
public class DocResults extends ResultsList<DocResult> implements ResultGroups, Iterable<DocResult> {

    private static final class SimpleDocCollector extends SimpleCollector {

        /** Index we're querying. */
        private final BlackLabIndex index;

        /** Field we're querying. */
        private final String field;

        /** Where to collect results. */
        private final List<DocResult> results;

        /** Stats for this query, to be updated as we collect results. */
        private final ResultsStatsPassive stats;

        /** First docId of the current segment. */
        private int docBase;

        /** Global document id of the metadata document, so we can skip it. */
        private final int metadataDocumentId;

        SimpleDocCollector(List<DocResult> results, BlackLabIndex index, String field, ResultsStatsPassive stats) {
            this.results = results;
            this.index = index;
            this.field = field;
            this.stats = stats;
            metadataDocumentId = index.metadata().metadataDocId();
        }

        @Override
        protected void doSetNextReader(LeafReaderContext context)
                throws IOException {
            docBase = context.docBase;
            super.doSetNextReader(context);
        }

        @Override
        public void collect(int docId) {
            int globalDocId = docId + docBase;
            if (globalDocId == metadataDocumentId) {
                // The metadata document shouldn't match any filter query
                // (only used internally)
                return;
            }
            if (results.size() >= Constants.JAVA_MAX_ARRAY_SIZE) {
                // (NOTE: ArrayList cannot handle more than BlackLab.JAVA_MAX_ARRAY_SIZE entries, and in general,
                //  List.size() will return Integer.MAX_VALUE if there's more than that number of items)
                throw new UnsupportedOperationException("Cannot handle more than " + Constants.JAVA_MAX_ARRAY_SIZE + " doc results");
            }
            stats.increment(true);
            results.add(DocResult.fromDoc(index, field, new PropertyValueDoc(globalDocId), 0));
        }

        @Override
        public ScoreMode scoreMode() {
            return ScoreMode.COMPLETE_NO_SCORES;
        }
    }

    /**
     * Construct an empty DocResults.
     * @param index index that was searched
     * @param field annotated field that was searched
     * @return document results
     */
    public static DocResults empty(BlackLabIndex index, String field) {
        return new DocResults(index, field);
    }

    /**
     * Construct a DocResults from a list of results.
     *
     * @param index index that was searched
     * @param field annotated field that was searched
     * @param results results
     * @param sampleParameters sample parameters (if this is a sample)
     * @param windowStats window stats (if this is a window)
     * @return document results
     */
    public static DocResults fromList(BlackLabIndex index, String field, List<DocResult> results, SampleParameters sampleParameters, WindowStats windowStats) {
        return new DocResults(index, field, results, sampleParameters, windowStats);
    }

    /**
     * Construct a DocResults from a Hits instance.
     *
     * @param index index that was searched
     * @param field annotated field that was searched
     * @param hits hits to get document results from
     * @param maxHitsToStorePerDoc how many hits to store per document, for displaying snippets (-1 for all)
     * @return document results
     */
    public static DocResults fromHits(BlackLabIndex index, String field, Hits hits, long maxHitsToStorePerDoc) {
        return new DocResults(index, field, hits, maxHitsToStorePerDoc);
    }

    /**
     * Don't use this, use BlackLabIndex.queryDocuments().
     *
     * @param index index that was searched
     * @param field annotated field that was searched
     * @param query query to execute
     * @return per-document results
     */
    public static DocResults fromQuery(BlackLabIndex index, String field, Query query) {
        return new DocResults(index, field, query);
    }

    /**
     * Iterator in our source hits object
     */
    private Iterator<EphemeralHit> sourceHitsIterator;

    /**
     * A partial list of hits in a doc, because we stopped iterating through the
     * Hits. (or null if we don't have partial doc hits) Pick this up when we
     * continue iterating through it.
     */
    private HitsMutable partialDocHits;

    /**
     * id of the partial doc we've done (because we stopped iterating through the
     * Hits), or -1 for no partial doc.
     */
    private int partialDocId = -1;

    private HitPropertyDoc groupByDoc;

    Lock ensureResultsReadLock;

    /** Largest number of hits in a single document */
    private long mostHitsInDocument = 0;

    private long totalHits = 0;

    private long resultObjects = 0;

    private WindowStats windowStats;

    private SampleParameters sampleParameters;

    private long maxHitsToStorePerDoc = 0;

    /** The Query this was created from, or null if it wasn't created from a Query.
     *
     * If created from a query, we can re-execute that query to e.g. count tokens in matching documents.
     */
    private Query query;

    /**
     * Total number of documents/tokens in the matched documents, or null if not yet determined.
     */
    private CorpusSize corpusSize = null;

    private MatchInfoDefs matchInfoDefs = null;

    private final ResultsStatsPassive stats;

    private ResultsStats.ResultsAwaiter getResultsAwaiter() {
        return new ResultsStats.ResultsAwaiter() {
            @Override
            public boolean processedAtLeast(long lowerBound) {
                return ensureResultsRead(lowerBound);
            }

            @Override
            public long allProcessed() {
                ensureResultsRead(-1);
                return results.size();
            }

            @Override
            public long allCounted() {
                return allProcessed();
            }
        };
    }

    /**
     * Construct an empty DocResults.
     * @param index index that was searched
     * @param field annotated field that was searched
     */
    protected DocResults(BlackLabIndex index, String field) {
        super(index, field);
        stats = new ResultsStatsPassive(getResultsAwaiter());
        stats.setDone();
    }

    /**
     * Construct per-document results objects from a Hits object
     *
     * @param index index that was searched
     * @param field annotated field that was searched
     * @param hits the hits to view per-document
     * @param maxHitsToStorePerDoc hits to store per document
     */
    protected DocResults(BlackLabIndex index, String field, Hits hits, long maxHitsToStorePerDoc) {
        super(index, field);
        this.groupByDoc = (HitPropertyDoc) new HitPropertyDoc(index).copyWith(PropContext.globalHits(hits));
        this.matchInfoDefs = hits.matchInfoDefs();
        this.sourceHitsIterator = hits.iterator();
        stats = new ResultsStatsPassive(getResultsAwaiter());
        this.maxHitsToStorePerDoc = maxHitsToStorePerDoc;
        partialDocHits = null;
        ensureResultsReadLock = new ReentrantLock();
    }

    /**
     * Wraps a list of DocResult objects with the DocResults interface.
     *
     * NOTE: the list is not copied but referenced!
     *
     * Used by DocGroups constructor.
     *
     * @param index index that was searched
     * @param field annotated field that was searched
     * @param results the list of results
     * @param windowStats window stats
     */
    protected DocResults(BlackLabIndex index, String field, List<DocResult> results, SampleParameters sampleParameters, WindowStats windowStats) {
        this(index, field);
        if (results.size() >= Constants.JAVA_MAX_ARRAY_SIZE) {
            // (NOTE: ArrayList cannot handle more than BlackLab.JAVA_MAX_ARRAY_SIZE entries, and in general,
            //  List.size() will return Integer.MAX_VALUE if there's more than that number of items)
            throw new UnsupportedOperationException("Cannot handle more than " + Constants.JAVA_MAX_ARRAY_SIZE + " doc results");
        }
        this.results = results;
        this.sampleParameters = sampleParameters;
        this.windowStats = windowStats;
        stats.add(results.size(), results.size());
    }

    private DocResults(BlackLabIndex index, String field, Query query) {
        this(index, field);
        this.query = query;
        if (index().isFragmentQuery(query)) {
            // The query can yield fragments as well as full documents. "Upcast" to only full documents.
            query = upcastFragmentsToFullDocuments(query);
        }
        // (NOTE: a better approach is to only read documents we're actually interested in instead of all of them; compare with Hits.
        //    even better: make DocResults abstract and provide two implementations, DocResultsFromHits and DocResultsFromQuery)
        results = new ArrayList<>();
        try {
            index.searcher().search(query, new SimpleDocCollector(results, index, field, stats));
        } catch (IOException e) {
            throw BlackLabException.wrapRuntime(e);
        }
    }

    /** If the query can yield fragments as well as full documents, "upcast" to only full documents.
     *
     * @param query the query
     * @return a query that only yields full documents
     */
    public static Query upcastFragmentsToFullDocuments(Query query) {
        // We do this by first separating into full documents and fragments. We upcast the fragments
        // using ToParentBlockJoinQuery, then combine the results with the full documents.
        Query parentFilter = BLInputDocument.docTypeQuery(BLInputDocument.DocType.DOCUMENT);
        Query childFilter = BLInputDocument.docTypeQuery(BLInputDocument.DocType.FRAGMENT);
        // Find the full documents that match the query (not fragments).
        Query parentMetadataQuery =
                new BooleanQuery.Builder()
                        .add(query, BooleanClause.Occur.MUST)
                        .add(parentFilter, BooleanClause.Occur.FILTER)
                        .build();
        // Find the fragments that match the query, then upcast to their parent documents.
        Query childMetadataQuery =
                new BooleanQuery.Builder()
                        .add(query, BooleanClause.Occur.MUST)
                        .add(childFilter, BooleanClause.Occur.FILTER)
                        .build();
        Query parentsFromChildren =
                new ToParentBlockJoinQuery(
                        childMetadataQuery,
                        new QueryBitSetProducer(parentFilter),
                        org.apache.lucene.search.join.ScoreMode.None);
        // Combine the two with OR.
        return new BooleanQuery.Builder()
                        .add(parentMetadataQuery, BooleanClause.Occur.SHOULD)
                        .add(parentsFromChildren, BooleanClause.Occur.SHOULD)
                        .build();
    }

    @Override
    public ResultsStats resultsStats() {
        return stats;
    }

    public WindowStats windowStats() {
        return windowStats;
    }

    public SampleParameters sampleParameters() {
        return sampleParameters;
    }

    public DocResults sort(DocProperty sortProp) {
        ensureResultsRead(-1);
        List<DocResult> sorted = new ArrayList<>(this.results);
        sorted.sort(sortProp);
        return DocResults.fromList(index, field, sorted, null, null);
    }

    /**
     * If we still have only partially read our Hits object, read some more of it
     * and add the hits.
     *
     * @param number the number of results we want to ensure have been read, or
     *               negative for all results
     * @return
     */
    @Override
    public boolean ensureResultsRead(long number) {
        try {
            if (resultsStats().done() || (number >= 0 && results.size() >= number))
                return results.size() >= number;

            while (!ensureResultsReadLock.tryLock()) {
                /*
                * Another thread is already counting, we don't want to straight up block until it's done
                * as it might be counting/retrieving all results, while we might only want trying to retrieve a small fraction
                * So instead poll our own state, then if we're still missing results after that just count them ourselves
                */
                Thread.sleep(50);
                if (resultsStats().done() || (number >= 0 && results.size() >= number))
                    return results.size() >= number;
            }

            try {
                // Fill list of document results
                HitsMutable docHits = partialDocHits;
                int lastDocId = partialDocId;

                while (sourceHitsIterator.hasNext() && (number < 0 || number > results.size())) {
                    EphemeralHit h = sourceHitsIterator.next();
                    int curDoc = h.doc();
                    if (curDoc != lastDocId) {
                        if (docHits != null) {
                            PropertyValueDoc doc = new PropertyValueDoc(lastDocId);
                            HitResults hitResults = HitResults.list(index, field, docHits);
                            long size = docHits.size();
                            addDocResultToList(doc, hitResults, size);
                        }

                        // OPT: use maxHitsToStorePerDoc to determine whether or not we need huge?
                        //       (but we do want to count the total number of hits in the doc even
                        //       if we don't store all of them)
                        docHits = HitsMutable.create(new Hits.Context(index, field, matchInfoDefs), -1, true, false);
                    }

                    docHits.add(h);
                    lastDocId = curDoc;
                }

                // add the final dr instance to the results collection
                if (docHits != null && docHits.size() > 0) {
                    if (sourceHitsIterator.hasNext()) {
                        partialDocId = lastDocId;
                        partialDocHits = docHits; // not done, continue from here later
                    } else {
                        PropertyValueDoc doc = new PropertyValueDoc(lastDocId);
                        HitResults hitResults = HitResults.list(index, field, docHits);
                        addDocResultToList(doc, hitResults, docHits.size());
                        sourceHitsIterator = null; // allow this to be GC'ed
                        partialDocHits = null;
                        stats.setDone();
                    }
                }
            } finally {
                ensureResultsReadLock.unlock();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // preserve interrupted status
            throw new InterruptedSearch(e);
        }
        return results.size() >= number;
    }

    private void addDocResultToList(PropertyValueDoc doc, HitResults docHits, long totalNumberOfHits) {
        if (results.size() >= Constants.JAVA_MAX_ARRAY_SIZE) {
            // (NOTE: ArrayList cannot handle more than BlackLab.JAVA_MAX_ARRAY_SIZE entries, and in general,
            //  List.size() will return Integer.MAX_VALUE if there's more than that number of items)
            throw new UnsupportedOperationException("Cannot handle more than " + Constants.JAVA_MAX_ARRAY_SIZE + " doc results");
        }

        DocResult docResult;
        if (maxHitsToStorePerDoc == 0)
            docResult = DocResult.fromHits(doc, HitResults.empty(index, field), totalNumberOfHits);
        else if (maxHitsToStorePerDoc > 0 && docHits.size() > maxHitsToStorePerDoc)
            docResult = DocResult.fromHits(doc, docHits.window(0, maxHitsToStorePerDoc), totalNumberOfHits);
        else
            docResult = DocResult.fromHits(doc, docHits, totalNumberOfHits);
        stats.increment(true);
        results.add(docResult);
        if (docHits.size() > mostHitsInDocument)
            mostHitsInDocument = docHits.size();
        totalHits += docHits.size();
        resultObjects += docHits.numberOfResultObjects() + 1;
    }

    public DocGroups group(DocProperty groupBy, long maxResultsToStorePerGroup) {
        ensureResultsRead(-1);

        Map<PropertyValue, List<DocResult>> groupLists = new HashMap<>();
        Object2IntOpenHashMap<PropertyValue> groupSizes = new Object2IntOpenHashMap<>();
        Object2LongOpenHashMap<PropertyValue> groupTokenSizes = new Object2LongOpenHashMap<>();

        String tokenLengthFieldName = field().name();
        DocPropertyAnnotatedFieldLength fieldLengthProp = new DocPropertyAnnotatedFieldLength(index, tokenLengthFieldName);

        for (DocResult r : this) {
            PropertyValue groupId = groupBy.get(r);
            List<DocResult> group = groupLists.computeIfAbsent(groupId, k -> new ArrayList<>());
            if (maxResultsToStorePerGroup < 0 || group.size() < maxResultsToStorePerGroup)
                group.add(r);
            int groupSize = groupSizes.getOrDefault(groupId, 0);
            long groupTokenSize = groupTokenSizes.getOrDefault(groupId, 0);
            long docLengthTokens = fieldLengthProp.get(r.identity().value()); // already excludes dummy closing token!
            if (groupSize == 0) {
                groupSize = 1;
                groupTokenSize = docLengthTokens;
            } else {
                groupSize++;
                groupTokenSize += docLengthTokens;
            }
            groupSizes.put(groupId, groupSize);
            groupTokenSizes.put(groupId, groupTokenSize);
        }
        List<DocGroup> results = new ArrayList<>();
        for (Map.Entry<PropertyValue, List<DocResult>> e : groupLists.entrySet()) {
            DocGroup docGroup = DocGroup.fromList(index, field, e.getKey(), e.getValue(), groupSizes.get(e.getKey()), groupTokenSizes.get(e.getKey()));
            results.add(docGroup);
        }
        return DocGroups.fromList(index, field, results, groupBy, null, null,
                -1, -1, -1);
    }

    /**
     * Get a window into the doc results
     *
     * @param first first document result to include
     * @param number maximum number of document results to include
     * @return the window
     */
    public DocResults window(long first, long number) {
        List<DocResult> resultsWindow = doWindow(this, first, number);
        boolean hasNext = resultsStats().processedAtLeast(first + resultsWindow.size() + 1);
        WindowStats windowStats = new WindowStats(hasNext, first, number, resultsWindow.size());
        return DocResults.fromList(index, field, resultsWindow, null, windowStats);
    }

    /**
     * Sum a property for all the documents.
     *
     * Can be used to calculate the total number of tokens in a subcorpus, for
     * example. Note that this does retrieve all results, so it may be slow for
     * large sets. In particular, you should try to call this method only for
     * DocResults created with BlackLabIndex.queryDocuments() (and not ones created with
     * Hits.perDocResults()) to avoid the overhead of fetching hits.
     *
     * @param numProp a numeric property to sum
     * @return the sum
     */
    public long intSum(DocProperty numProp) {
        return intSum(docResult -> ((PropertyValueInt)numProp.get(docResult)).value());
    }

    /**
     * Sum a property for all the documents.
     *
     * Can be used to calculate the total number of tokens in a subcorpus, for
     * example. Note that this does retrieve all results, so it may be slow for
     * large sets. In particular, you should try to call this method only for
     * DocResults created with BlackLabIndex.queryDocuments() (and not ones created with
     * Hits.perDocResults()) to avoid the overhead of fetching hits.
     *
     * @param f a numeric property to sum
     * @return the sum
     */
    public long intSum(Function<DocResult, Long> f) {
        ensureResultsRead(-1);
        long sum = 0;
        for (DocResult result : results)
            sum += f.apply(result);
        return sum;
    }

    @Override
    public long sumOfGroupSizes() {
        return totalHits;
    }

    @Override
    public long largestGroupSize() {
        ensureResultsRead(-1);
        return mostHitsInDocument;
    }

    public DocResult get(PropertyValue prop) {
        ensureResultsRead(-1);
        return results.stream().filter(d -> d.identity().equals(prop)).findFirst().orElse(null);
    }

    @Override
    public HitProperty groupCriteria() {
        return groupByDoc;
    }

    public DocResults filter(DocProperty property, PropertyValue value) {
        List<DocResult> list = StreamSupport.stream(this.spliterator(), false).filter(g -> property.get(g).equals(value)).toList();
        return DocResults.fromList(index, field, list, null, null);
    }

    /**
     * Take a sample of hits by wrapping an existing Hits object.
     *
     * @param sampleParameters sample parameters
     * @return the sample
     */
    public DocResults sample(SampleParameters sampleParameters) {
        return DocResults.fromList(index, field, doSample(this, sampleParameters), sampleParameters, null);
    }

    @Override
    public long numberOfResultObjects() {
        return resultObjects;
    }

    /**
     * Determine the size of the subcorpus defined by this set of documents.
     *
     * Counts number of documents and tokens.
     *
     * This is fast if the query was created from a Query object (and the index contains DocValues),
     * but slower if it was created from Hits or a list of DocResult objects.
     *
     * @return subcorpus size
     */
    public CorpusSize subcorpusSize() {
        return subcorpusSize(true);
    }

    /**
     * Determine the size of the subcorpus defined by this set of documents.
     *
     * Counts number of documents and tokens (if countTokens is true).
     *
     * This is fast if the query was created from a Query object (and the index contains DocValues),
     * but slower if it was created from Hits or a list of DocResult objects.
     *
     * @param countTokens whether or not to count tokens (slower)
     * @return subcorpus size
     */
    public CorpusSize subcorpusSize(boolean countTokens) {
        if (corpusSize == null || countTokens && !corpusSize.getTotalCount().hasTokenCount()) {
            long numberOfTokens;
            long numberOfDocuments;
            Map<String, CorpusSize.Count> tokensPerField = new LinkedHashMap<>();
            if (query != null) {

                // Rewrite query (we store the original query, not the rewritten one)
                Query rewritten;
                try {
                    rewritten = query.rewrite(index().searcher());
                } catch (IOException e) {
                    throw new InvalidIndex(e);
                }

                // Fast approach: use the DocValues for the token length field
                try {
                    numberOfTokens = countTokens ? 0 : -1;
                    numberOfDocuments = 0;
                    Weight weight = index.searcher().createWeight(rewritten, ScoreMode.COMPLETE_NO_SCORES, 1.0f);
                    List<AnnotatedField> tokenLengthFields = index.annotatedFields().stream().toList();
                    assert !(index instanceof MockBlackLabIndex); // doesn't have IndexReader; suppress SonarCloud warning about NPE
                    for (LeafReaderContext r: index.reader().leaves()) {
                        LeafReader reader = r.reader();
                        Bits liveDocs = reader.getLiveDocs();
                        Scorer scorer = weight.scorer(r);
                        if (scorer != null) {
                            DocIdSetIterator it = scorer.iterator();
                            //NumericDocValues tokenLengthValues = countTokens ? DocValues.getNumeric(reader, tokenLengthField) : null;
                            Map<String, NumericDocValues> tokenLengthValuesPerField = new LinkedHashMap<>();
                            tokenLengthFields.forEach(field -> {
                                try {
                                    tokenLengthValuesPerField.put(field.name(), countTokens ? DocValues.getNumeric(reader, field.tokenLengthField()) : null);
                                    tokensPerField.computeIfAbsent(field.name(), __ -> new CorpusSize.Count(0, 0));
                                } catch (IOException e) {
                                    throw new InvalidIndex(e);
                                }
                            });
                            while (true) {
                                int docId = it.nextDoc();
                                if (docId == DocIdSetIterator.NO_MORE_DOCS)
                                    break;
                                if (liveDocs == null || liveDocs.get(docId)) {
                                    numberOfDocuments++;
                                    if (countTokens) {
                                        for (Map.Entry<String, NumericDocValues> entry : tokenLengthValuesPerField.entrySet()) {
                                            String fieldName = entry.getKey();
                                            NumericDocValues tokenLengthValuesForField = entry.getValue();
                                            if (tokenLengthValuesForField != null) {
                                                long tokens = tokenLengthValuesForField.advanceExact(docId) ?
                                                        BlackLabIndex.decodeTokenLengthField((int)tokenLengthValuesForField.longValue()) : 0;
                                                if (tokens > 0) {
                                                    numberOfTokens += tokens;
                                                    tokensPerField.compute(fieldName, (k, v) -> {
                                                        v.add(1, tokens);
                                                        return v;
                                                    });
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (IOException e) {
                    throw new InvalidIndex("Error determining token count", e);
                }
            } else {
                // Slow approach: get the stored field value from each Document
                // (note that DocPropertyAnnotatedFieldLength already excludes the dummy closing token)
                //TODO: use DocValues as well (a bit more complex, because we can't re-run the query)
                numberOfTokens = 0;
                for (AnnotatedField field: index.annotatedFields()) {
                    DocProperty propTokens = new DocPropertyAnnotatedFieldLength(index, field.name());
                    CorpusSize.Count thisFieldCount = new CorpusSize.Count(0, 0);
                    StreamSupport.stream(this.spliterator(), false).forEach(fieldValue -> {
                        PropertyValueInt tokens = (PropertyValueInt) propTokens.get(fieldValue);
                        if (tokens != null && tokens.value() > 0) {
                            thisFieldCount.add(1, tokens.value());
                        }
                    });
                    //long thisFieldNumberOfTokens = countTokens ? intSum(propTokens) : -1;
                    numberOfTokens += thisFieldCount.getTokens();
                    tokensPerField.put(field.name(), thisFieldCount);
                }
                numberOfDocuments = size();
            }
            corpusSize = new CorpusSize(new CorpusSize.Count(numberOfDocuments, numberOfTokens), tokensPerField);
        }
        return corpusSize;
    }

    public Query query() {
        return query;
    }

    public long getNumberOfHits() {
        long numberOfHits = 0;
        for (DocResult dr : this) {
            numberOfHits += dr.size();
        }
        return numberOfHits;
    }

    @Override
    public String toString() {
        return "DocResults{" +
                "groupByDoc=" + groupByDoc +
                ", totalHits=" + totalHits +
                ", windowStats=" + windowStats +
                ", sampleParameters=" + sampleParameters +
                '}';
    }
}
