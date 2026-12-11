package nl.inl.blacklab.codec;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.SortedMap;
import java.util.TreeMap;

import org.apache.lucene.codecs.CodecUtil;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.store.ByteArrayDataOutput;
import org.apache.lucene.store.DataOutput;
import org.apache.lucene.store.IndexInput;
import org.apache.lucene.store.IndexOutput;
import org.apache.lucene.util.BytesRef;

import com.ibm.icu.text.Collator;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrays;
import nl.inl.blacklab.Constants;
import nl.inl.blacklab.analysis.PayloadUtils;
import nl.inl.blacklab.codec.tokens.TokensCodec;
import nl.inl.blacklab.forwardindex.Collators;
import nl.inl.blacklab.index.BLFieldType;
import nl.inl.blacklab.search.indexmetadata.AnnotatedFieldNameUtil;
import nl.inl.blacklab.search.indexmetadata.MatchSensitivity;

/**
 * Hook into the postings writer to construct the forward index.
 *
 * Reverses the reverse index while it's being written, constructing the forward index.
 *
 * First we write a temporary dump of the term vector, and keep track of
 * where we can find term occurrences per document so we can reverse this
 * file later.
 * (we iterate per field & term first, because that is how Lucene's reverse
 *  index stores the information. What we need is per field, then per document
 *  (we're trying to reconstruct the document), so we will do that below.
 *  we use temporary files because this might take a huge amount of memory)
 * (use a LinkedHashMap to maintain the same field order when we write the tokens below)
 */
class PWPluginForwardIndex implements PWPlugin {

    private final BlackLabPostingsWriter postingsWriter;

    private final Map<String, ForwardIndexFieldMutable> fiFields = new HashMap<>();

    private final IndexOutput outTokensIndexFile;
    private final IndexOutput outTokensFile;
    private final IndexOutput termIndexFile;
    private final IndexOutput termsFile;
    private final IndexOutput termsOrderFile;

    /**
     * Doc lengths per annotated field (e.g. "contents").
     *
     * We keep track of doc lengths so we can preallocate our forward index structure.
     * (we do this per annotated field, e.g. contents, NOT per annotation, e.g. contents%word@s,
     * because all annotations on the same field have the same length)
     */
    private final Map<String, Int2IntOpenHashMap> docLengthsPerAnnotatedField = new HashMap<>();

    /**
     * Keep track of where we can find term occurrences per document so we can reverse term vector
     * file later.
     */
    private final Map<String, LengthsAndOffsetsPerDocument> field2docTermVecFileOffsets = new LinkedHashMap<>();

    /**
     * Temporary term vector file that will be reversed to form the forward index
     */
    private IndexOutput outTempTermVectorFile;


    // Per field

    /**
     * Term index offset
     */
    private ForwardIndexFieldMutable currentField;

    private LengthsAndOffsetsPerDocument lengthsAndOffsetsPerDocument;

    private List<String> termsList;


    // Per term

    private int currentTermId;


    // Per document

    private int currentDocId;

    private int currentDocLength;

    private byte[] currentDocPositionsArray;

    private DataOutput currentDocPositionsOutput;

    private int currentDocOccurrencesWritten;

    /** Collators to use to determine (in)sensitive sort values. */
    private Collators collators;

    public PWPluginForwardIndex(BlackLabPostingsWriter postingsWriter) throws IOException {
        this.postingsWriter = postingsWriter;

        outTokensIndexFile = postingsWriter.createOutput(BlackLabPostingsFormat.TOKENS_INDEX_EXT);
        outTokensFile = postingsWriter.createOutput(BlackLabPostingsFormat.TOKENS_EXT);
        termIndexFile = postingsWriter.createOutput(BlackLabPostingsFormat.TERMINDEX_EXT);
        termsFile = postingsWriter.createOutput(BlackLabPostingsFormat.TERMS_EXT);
        termsOrderFile = postingsWriter.createOutput(BlackLabPostingsFormat.TERMORDER_EXT);
        outTempTermVectorFile = postingsWriter.createOutput(BlackLabPostingsFormat.TERMVEC_TMP_EXT);
    }

    static int[] getDocumentContents(int docLength,
            IndexInput inTermVectorFile, TermVecFileOffsetPerTermId termPosOffsets)
            throws IOException {

        final int[] tokensInDoc = new int[docLength]; // reconstruct the document here

        // NOTE: sometimes docs won't have any values for a field, but we'll
        //   still write all NO_TERMs in this case. This is similar to sparse
        //   fields (e.g. the field that stores <p> <s> etc.) which also have a
        //   lot of NO_TERMs.
        Arrays.fill(tokensInDoc, Constants.NO_TERM);

        // For each term...
        for (Entry<Integer/*term ID*/, Long/*file offset*/> e: termPosOffsets.entrySet()) {
            int termId = e.getKey();
            inTermVectorFile.seek(e.getValue());
            int nOccurrences = inTermVectorFile.readInt();
            // For each occurrence...
            for (int i = 0; i < nOccurrences; i++) {
                int position = inTermVectorFile.readInt();
                tokensInDoc[position] = termId;
            }
        }

        return tokensInDoc;
    }

    interface TermAccessor {
        String get(int i);

        int size();
    }

    static class TermAccessorList implements TermAccessor {
        List<String> terms;

        public TermAccessorList(List<String> terms) {
            this.terms = terms;
        }

        public String get(int i) {
            return terms.get(i);
        }

        public int size() {
            return terms.size();
        }
    }

    /**
     * Given a list of terms, determine the indices to sort them.
     *
     * The first item in the array is the index of the first term in a sorted list, etc.
     *
     * Example: getTermSortOrder(['b','c','a']) --> [2, 0, 1]
     *
     * @param result array to be sorted (must already be populated with all the term ids!)
     * @param terms interface to access term string by term id (and get number of terms)
     * @param collator collator to use to compare terms
     */
    static void getTermSortOrder(int[] result, TermAccessor terms, Collator collator) {
        // NOTE: We used to calculate CollationKeys for all terms, then sort on those.
        // This was faster, but didn't produce the same outcomes as Collator.compare() does!
        // With ICU4j, Collator.compare() slower but more correct; CollationKeys are suitable for sorting, not for
        // e.g. doing binary search later.
        // Java's own Collators don't have this difference, but don't handle everything and are slower.
        IntArrays.parallelQuickSort(result, (a, b) -> collator.compare(terms.get(a), terms.get(b)));
    }

    /**
     * Get an array of sort values for the given term ids, based on the given sorted term id array.
     *
     * Essentially inverts sortedTermIds so the values become the indexes and vice versa.
     * Also makes sure that if multiple terms are considered equal (insensitive comparison),
     * they all get the same sort value. This MUST be the lowest sort value, for consistency.
     *
     * @param result output array; will be filled with the correct sort value for each term id
     * @param terms interface to access terms by id
     * @param sortedTermIds array of term ids sorted by term string
     * @param collator collator to use for comparing terms
     * @return an array of sort values in order of term ids (i.e. first item is the sort value for term id 0, etc.)
     */
    static void getTermIdToSortValueArray(int[] result, TermAccessor terms, int[] sortedTermIds, Collator collator) {
        int prevSortPosition = -1;
        int prevTermId = -1;
        for (int i = 0; i < sortedTermIds.length; i++) {
            int termId = sortedTermIds[i];
            int sortPosition = i;
            if (prevTermId >= 0 && collator.equals(terms.get(prevTermId), terms.get(termId))) {
                // Keep the same sort position because the terms are the same
                sortPosition = prevSortPosition;
            } else {
                // Remember the sort position in case the next term is identical
                prevSortPosition = sortPosition;
            }
            result[termId] = sortPosition;
            prevTermId = termId;
        }
    }

    /**
     * Write the tokens to the tokens file.
     *
     * Also records offset, length and encoding in the tokens index file.
     *
     * Chooses the most appropriate encoding for the tokens and records this choice in
     * the tokens index file.
     *
     * @param outTokensIndexFile token index file
     * @param outTokensFile      tokens file
     * @param tokensInDoc        tokens to write
     * @throws IOException       When failing to write
     */
    static void writeTokensInDoc(IndexOutput outTokensIndexFile, IndexOutput outTokensFile, int[] tokensInDoc) throws IOException {
        // Choose the best codec for this array of tokens
        TokensCodec codec = TokensCodec.choose(tokensInDoc);

        // Write offset in the tokens file, doc length in tokens and tokens codec used
        outTokensIndexFile.writeLong(outTokensFile.getFilePointer());
        outTokensIndexFile.writeInt(tokensInDoc.length);
        codec.writeHeader(outTokensIndexFile);
        codec.writeTokens(tokensInDoc, outTokensFile);
    }

    @Override
    public void close() throws IOException {
        if (outTempTermVectorFile != null) {
            outTempTermVectorFile.close();
            outTempTermVectorFile = null;
        }
        termsOrderFile.close();
        termsFile.close();
        termIndexFile.close();
        outTokensFile.close();
        outTokensIndexFile.close();
    }

    @Override
    public boolean startField(FieldInfo fieldInfo) {

        // Should this field get a forward index?
        if (!BLFieldType.doesFieldHaveForwardIndex(fieldInfo))
            return false;

        // Make sure doc lengths are shared between all annotations for a single annotated field.
        Int2IntOpenHashMap docLengths = docLengthsPerAnnotatedField.computeIfAbsent(
                AnnotatedFieldNameUtil.getBaseName(fieldInfo.name), __ -> new Int2IntOpenHashMap());

        // Write the term vector file and keep track of where we can find term occurrences per document,
        // so we can turn this into the actual forward index below.
        currentField = fiFields.computeIfAbsent(fieldInfo.name, ForwardIndexFieldMutable::new);

        // We're creating a forward index for this field.
        // That also means that the payloads will include an "is-primary-value" indicator,
        // so we know which value to store in the forward index (the primary value, i.e.
        // the first value, to be used in concordances, sort, group, etc.).
        // We must skip these indicators when working with other payload info. See PayloadUtils
        // for details.

        // Record starting offset of field in termindex file (written to fields file later)
        currentField.setTermIndexOffset(termIndexFile.getFilePointer());

        // Collators to use for sorting terms in this field.
        collators = BLFieldType.getFieldCollators(fieldInfo);

        // Keep track of where to find term positions for each document
        // (for reversing index)
        // The map is keyed by docId and stores a list of offsets into the
        // temporary termvector file where the occurrences for each term can be
        // found.
        lengthsAndOffsetsPerDocument =
                field2docTermVecFileOffsets.computeIfAbsent(fieldInfo.name,
                        __ -> new LengthsAndOffsetsPerDocument(docLengths));

        termsList = new ArrayList<>();

        currentTermId = 0;
        return true;
    }

    @Override
    public void endField() throws IOException {
        currentField.setNumberOfTerms(termsList.size());
        currentField.setTermOrderOffset(termsOrderFile.getFilePointer());

        // Write term IDs and sort orders
        writeTermIdsAndSortOrders(collators.get(MatchSensitivity.INSENSITIVE));
        writeTermIdsAndSortOrders(collators.get(MatchSensitivity.SENSITIVE));
    }

    private void writeTermIdsAndSortOrders(Collator collator) throws IOException {
        int[] sortPositionToTermId = new int[termsList.size()];
        for (int i = 0; i < sortPositionToTermId.length; ++i) sortPositionToTermId[i] = i;
        TermAccessorList terms = new TermAccessorList(termsList);
        getTermSortOrder(sortPositionToTermId, terms, collator);
        int[] termIdToSortPosition = new int[sortPositionToTermId.length];
        getTermIdToSortValueArray(termIdToSortPosition, terms, sortPositionToTermId, collator);
        for (int i: termIdToSortPosition)
            termsOrderFile.writeInt(i);
        for (int i: sortPositionToTermId)
            termsOrderFile.writeInt(i);
    }

    @Override
    public void startTerm(BytesRef term) throws IOException {
        // Write the term to the terms file
        String termString = term.utf8ToString();
        termIndexFile.writeLong(termsFile.getFilePointer()); // where to find term string
        termsFile.writeString(termString);

        // NOTE: we add the term here even though it may not have any occurrences that will be written
        //   to the forward index. This is because we only write primary terms to the forward index
        //   (if multiple terms occur at the same position, we only write the first one).
        //   We could keep track of whether a term has any occurrences and only write it if it does,
        //   but better would probably be to write all terms to the forward index at some point.
        //   This would complicate the forward index structure though.
        termsList.add(termString);
    }

    @Override
    public void endTerm() {
        currentTermId++;
    }

    @Override
    public void startDocument(int docId, int nOccurrences) {
        // Keep track of term positions offsets in term vector file
        this.currentDocId = docId;
        currentDocLength = -1;
        currentDocPositionsArray = new byte[nOccurrences * Integer.BYTES];
        currentDocPositionsOutput = new ByteArrayDataOutput(currentDocPositionsArray);
        currentDocOccurrencesWritten = 0;
    }

    @Override
    public void endDocument() throws IOException {
        if (currentDocLength > -1)
            lengthsAndOffsetsPerDocument.updateFieldLength(currentDocId, currentDocLength);

        // Write the positions where this term occurs as primary value
        // (will be reversed below to get the forward index)
        lengthsAndOffsetsPerDocument.putTermOffset(currentDocId, currentTermId,
                outTempTermVectorFile.getFilePointer());
        outTempTermVectorFile.writeInt(currentDocOccurrencesWritten);
        if (currentDocOccurrencesWritten > 0) {
            outTempTermVectorFile.writeBytes(currentDocPositionsArray, 0,
                    currentDocOccurrencesWritten * Integer.BYTES);
        }

    }

    @Override
    public void termOccurrence(int position, BytesRef payload) throws IOException {
        // Go through each occurrence of term in this doc,
        // gathering the positions where this term occurs as a "primary value"
        // (the first value at this token position, which we will store in the
        //  forward index). Also determine docLength.
        if (position >= currentDocLength)
            currentDocLength = position + 1;
        // Is this a primary value or a secondary one?
        // Primary values are e.g. the original word from the document,
        // and will be stored in the forward index to be used for concordances,
        // sorting and grouping. Secondary values may be synonyms or stemmed versions
        // and will not be stored in the forward index.
        if (PayloadUtils.isPrimaryValue(payload)) {
            // primary value; write to buffer
            currentDocPositionsOutput.writeInt(position);
            currentDocOccurrencesWritten++;
        }
    }

    @Override
    public void finish() throws IOException {
        if (outTempTermVectorFile != null) {
            CodecUtil.writeFooter(outTempTermVectorFile);
            outTempTermVectorFile.close();
            outTempTermVectorFile = null;
        }

        // Reverse the reverse index to create forward index
        // (this time we iterate per field and per document first, then reconstruct the document by
        //  looking at each term's occurrences. This produces our forward index)
        try (IndexInput inTermVectorFile = postingsWriter.openInput(BlackLabPostingsFormat.TERMVEC_TMP_EXT);
                IndexOutput fieldsFile = postingsWriter.createOutput(BlackLabPostingsFormat.FIELDS_EXT)) {

            // For each field...
            for (Entry<String, LengthsAndOffsetsPerDocument> fieldEntry: field2docTermVecFileOffsets.entrySet()) {
                String luceneField = fieldEntry.getKey();
                LengthsAndOffsetsPerDocument docPosOffsets = fieldEntry.getValue();

                // Record starting offset of field in tokensindex file,
                // and write the field information to the fields file
                ForwardIndexFieldMutable fieldMutable = fiFields.get(luceneField);
                fieldMutable.setTokensIndexOffset(outTokensIndexFile.getFilePointer());
                fieldMutable.write(fieldsFile);

                // Make sure we know our document lengths
                String annotatedFieldName = AnnotatedFieldNameUtil.getBaseName(luceneField);
                Int2IntOpenHashMap docLengths = docLengthsPerAnnotatedField.get(annotatedFieldName);

                // For each document...
                for (int docId = 0; docId < postingsWriter.maxDoc(); docId++) {
                    final int docLength = docLengths.getOrDefault(docId, 0);
                    TermVecFileOffsetPerTermId offsets = docPosOffsets.get(docId);
                    int[] termIds = getDocumentContents(docLength, inTermVectorFile, offsets);
                    writeTokensInDoc(outTokensIndexFile, outTokensFile, termIds);
                }
            }
            CodecUtil.writeFooter(fieldsFile);
        } finally {
            // Clean up after ourselves
            postingsWriter.deleteIndexFile(BlackLabPostingsFormat.TERMVEC_TMP_EXT);
        }

        CodecUtil.writeFooter(outTokensIndexFile);
        CodecUtil.writeFooter(outTokensFile);
        CodecUtil.writeFooter(termIndexFile);
        CodecUtil.writeFooter(termsFile);
        CodecUtil.writeFooter(termsOrderFile);
    }

    /**
     * Offset in term vector file per term id for a single doc and field.
     *
     * Keeps track of position in the term vector file where the occurrences of each term id
     * are stored for a single document and field.
     */
    static class TermVecFileOffsetPerTermId extends LinkedHashMap<Integer, Long> {
        // intentionally blank; this is just a typedef for readability
    }

    /**
     * Keeps track of tokens length and term vector file offsets for a single Lucene field.
     *
     * Tokens length is shared between all Lucene fields belonging to a single annotated
     * field, because those all have the same length.
     */
    static class LengthsAndOffsetsPerDocument {
        /** For each document id (key), the length in tokens of the annotated field this Lucene field is a part of.
         *  (shared with other annotations on this annotated field) */
        private final Map<Integer, Integer> docId2annotatedFieldTokenLengths;

        /** For each document id (key), record the term vector file offsets (value). */
        private final SortedMap<Integer, TermVecFileOffsetPerTermId> docId2TermVecFileOffsets = new TreeMap<>();

        LengthsAndOffsetsPerDocument(Map<Integer, Integer> docId2annotatedFieldTokenLengths) {
            this.docId2annotatedFieldTokenLengths = docId2annotatedFieldTokenLengths;
        }

        void putTermOffset(int docId, int termId, long filePointer) {
            TermVecFileOffsetPerTermId vecFileOffsetsPerTermId =
                    docId2TermVecFileOffsets.computeIfAbsent(docId, k -> new TermVecFileOffsetPerTermId());
            vecFileOffsetsPerTermId.put(termId, filePointer);
        }

        void updateFieldLength(int docId, int length) {
            docId2annotatedFieldTokenLengths.compute(docId, (k, v) -> v == null ? length : Math.max(v, length));
        }

        TermVecFileOffsetPerTermId get(int docId) {
            TermVecFileOffsetPerTermId termVecFileOffsetPerTermId = docId2TermVecFileOffsets.get(docId);
            if (termVecFileOffsetPerTermId == null) {
                termVecFileOffsetPerTermId = new TermVecFileOffsetPerTermId();
            }
            return termVecFileOffsetPerTermId;
        }
    }

}
