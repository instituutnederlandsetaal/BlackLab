package nl.inl.blacklab.codec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.apache.lucene.backward_codecs.store.EndiannessReverserUtil;
import org.apache.lucene.codecs.CodecUtil;
import org.apache.lucene.codecs.StoredFieldsReader;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.index.FieldInfos;
import org.apache.lucene.index.IndexFileNames;
import org.apache.lucene.index.SegmentInfo;
import org.apache.lucene.index.StoredFieldVisitor;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.IOContext;
import org.apache.lucene.store.IndexInput;

import nl.inl.blacklab.Constants;
import nl.inl.blacklab.contentstore.ContentStoreSegmentReader;
import nl.inl.blacklab.exceptions.InvalidIndex;
import nl.inl.blacklab.index.BLFieldType;

public abstract class BlackLabStoredFieldsReader extends StoredFieldsReader {

    /** How large we allow the block decoding buffer to become before throwing an error. */
    private static final int MAX_DECODE_BUFFER_LENGTH = 100_000;

    /** Size in bytes of a record in the docindex file */
    private static final int DOCINDEX_RECORD_SIZE = Integer.BYTES + Byte.BYTES;

    /** Size in bytes of a record in the valueindex file */
    private static final int VALUEINDEX_RECORD_SIZE = Byte.BYTES + Integer.BYTES + Byte.BYTES + 2 * Long.BYTES;

    /** Size in bytes of a record in the blockindex file */
    private static final int BLOCKINDEX_RECORD_SIZE = Integer.BYTES;

    /** How many bytes a UTF-8 codepoint can take at most, for reserving buffer space */
    private static final int UTF8_MAX_BYTES_PER_CHAR = 4;

    /** How much space to reserve in the buffer for decoding overhead*/
    private static final int ESTIMATED_DECODE_OVERHEAD = 1024;

    /** Our segment directory */
    protected final Directory directory;

    /** Info about our segment */
    protected final SegmentInfo segmentInfo;

    /** Lucene I/O context (?) */
    protected final IOContext ioContext;

    /** Information about the fields in this segment */
    protected final FieldInfos fieldInfos;

    /** Lucene stored fields reader we delegate to for non-content-store fields */
    protected final StoredFieldsReader delegate;

    /** Fields with a content store and their field index. */
    protected final Map<String, Integer> contentStoreFieldIndexes = new HashMap<>();

    /** Offset for each doc in the valueindex file, and number of fields stored */
    protected final IndexInput _docIndexFile;

    /** Information about field, value length, codec, and offsets in the block* files */
    protected final IndexInput _valueIndexFile;

    /** Offsets in the blocks file (1 or more for each value stored) */
    protected final IndexInput _blockIndexFile;

    /** Encoded data blocks */
    protected final IndexInput _blocksFile;

    /** Offset in docIndex file after header, so we can calculate doc offsets. */
    protected final long docIndexFileOffset;

    /** How many characters from the document do we encode into a data block? */
    protected final int blockSizeChars;

    /** Stored fields format name. */
    final String storedFieldsFormatName;

    /** Lowest supported version. */
    final int minVersion;

    /** Highest supported version. */
    final int maxVersion;
    /** Name of the StoredFieldsFormat we delegate to.
     *  We check the index files to make sure this matches. */
    protected String delegateFormatName;

    /** Whether we need to reverse the endianness of the data. */
    protected final boolean reverseEndian;

    public BlackLabStoredFieldsReader(String storedFieldsFormatName, int minVersion, int maxVersion,
            Directory directory, SegmentInfo segmentInfo, IOContext ioContext, FieldInfos fieldInfos,
            StoredFieldsReader delegate, String delegateFormatName, boolean reverseEndian) throws IOException {
        this.storedFieldsFormatName = storedFieldsFormatName;
        this.minVersion = minVersion;
        this.maxVersion = maxVersion;
        this.directory = directory;
        this.segmentInfo = segmentInfo;
        this.ioContext = ioContext;
        this.fieldInfos = fieldInfos;
        this.delegate = delegate;
        this.delegateFormatName = delegateFormatName; // check that this matches what was written
        this.reverseEndian = reverseEndian;
        _docIndexFile = openInput(BlackLabStoredFieldsFormat.DOCINDEX_EXT, directory, segmentInfo, ioContext);
        _valueIndexFile = openInput(BlackLabStoredFieldsFormat.VALUEINDEX_EXT, directory, segmentInfo, ioContext);
        _blockIndexFile = openInput(BlackLabStoredFieldsFormat.BLOCKINDEX_EXT, directory, segmentInfo, ioContext);
        _blocksFile = openInput(BlackLabStoredFieldsFormat.BLOCKS_EXT, directory, segmentInfo, ioContext);

        docIndexFileOffset = _docIndexFile.getFilePointer(); // remember offset after header so we can calculate doc offsets.
        IndexInput fieldsFile = openInput(BlackLabStoredFieldsFormat.FIELDS_EXT, directory, segmentInfo, ioContext);
        blockSizeChars = fieldsFile.readInt();
        while (fieldsFile.getFilePointer() < (fieldsFile.length() - CodecUtil.footerLength())) {
            String fieldName = fieldsFile.readString();
            int fieldIndex = contentStoreFieldIndexes.size();
            contentStoreFieldIndexes.put(fieldName, fieldIndex);
        }
        fieldsFile.close();
    }

    /**
     * Create a lightweight copy that shares the original's open files.
     *
     * Lucene clones stored fields readers frequently (e.g. on every LeafReader.storedFields() call)
     * and never closes those clones, so we must not open (memory-map) the files again here.
     *
     * @param original reader to copy
     * @param delegate delegate reader for the copy (e.g. a clone or merge instance of the original's delegate)
     */
    protected BlackLabStoredFieldsReader(BlackLabStoredFieldsReader original, StoredFieldsReader delegate) {
        this.storedFieldsFormatName = original.storedFieldsFormatName;
        this.minVersion = original.minVersion;
        this.maxVersion = original.maxVersion;
        this.directory = original.directory;
        this.segmentInfo = original.segmentInfo;
        this.ioContext = original.ioContext;
        this.fieldInfos = original.fieldInfos;
        this.delegate = delegate;
        this.delegateFormatName = original.delegateFormatName;
        this.reverseEndian = original.reverseEndian;
        this.contentStoreFieldIndexes.putAll(original.contentStoreFieldIndexes);
        this.docIndexFileOffset = original.docIndexFileOffset;
        this.blockSizeChars = original.blockSizeChars;
        // IndexInput.clone() is not thread-safe; contentStore() also clones under this lock
        synchronized (original) {
            _docIndexFile = original._docIndexFile.clone();
            _valueIndexFile = original._valueIndexFile.clone();
            _blockIndexFile = original._blockIndexFile.clone();
            _blocksFile = original._blocksFile.clone();
        }
    }

    /** Lucene 8 uses big-endian, Lucene 9 little-endian */
    public IndexInput openInputCorrectEndian(Directory directory, String fileName, IOContext ioContext) throws
            IOException {
        if (reverseEndian) {
            return EndiannessReverserUtil.openInput(directory, fileName, ioContext); // flip for Lucene 9
        } else {
            return directory.openInput(fileName, ioContext);
        }
    }

    /**
     * Open a custom file for reading and check the header.
     *
     * Also detect the delegate format name, or check if it matches the one we already detected.
     *
     * @param extension   extension of the file to open (will automatically be prefixed with "blfi.")
     * @param directory   segment directory
     * @param segmentInfo segment info
     * @param ioContext   I/O context
     * @return handle to the opened segment file
     */
    protected IndexInput openInput(String extension, Directory directory, SegmentInfo segmentInfo, IOContext ioContext) throws IOException {
        String segmentSuffix = "";
        String fileName = IndexFileNames.segmentFileName(segmentInfo.name, segmentSuffix, extension);
        IndexInput input = openInputCorrectEndian(directory, fileName, ioContext);
        try {
            // Check index header
            String codecName = storedFieldsFormatName + "_" + extension;
            CodecUtil.checkIndexHeader(input, codecName, minVersion,
                    maxVersion, segmentInfo.getId(), segmentSuffix);

            // Set or check delegate format name
            String delegateFN = input.readString();
            if (delegateFormatName == null)
                delegateFormatName = delegateFN;
            if (!delegateFormatName.equals(delegateFN))
                throw new IOException("Segment file " + fileName + " contains wrong delegate format name: " +
                        delegateFN + " (expected " + delegateFormatName + ")");
            return input;
        } catch (Exception e) {
            input.close();
            throw e;
        }
    }

    @Override
    public void document(int docId, StoredFieldVisitor storedFieldVisitor) throws IOException {
        // Visit each regular stored field.
        delegate.document(docId, storedFieldVisitor);

        // Visit each content store field.
        for (FieldInfo fieldInfo: fieldInfos) {
            switch (storedFieldVisitor.needsField(fieldInfo)) {
            case YES:
                // Visit this field.
                if (BLFieldType.isContentStoreField(fieldInfo) && this.contentStoreFieldIndexes.containsKey(fieldInfo.name)) {
                    visitContentStoreDocument(docId, fieldInfo, storedFieldVisitor);
                }
                break;
            case NO:
                // No, we don't want to visit this field.
                break;
            case STOP:
                // We should stop visiting fields altogether.
                return;
            }
        }
    }

    /**
     * Retrieve contents from content store and pass them to visitor.
     *
     * This is used when retrieving the entire field value from Lucene, and when segments are merged.
     *
     * @param docId              document id
     * @param storedFieldVisitor visitor that needs the contents
     */
    private void visitContentStoreDocument(int docId, FieldInfo fieldInfo, StoredFieldVisitor storedFieldVisitor)
            throws IOException {
        // TODO look into character encoding
        byte[] contents = contentStore().getBytes(docId, fieldInfo.name);
        //String contents = contentStore().getValue(docId, fieldInfo.name);
        if (contents != null) {
            String value = new String(contents, StandardCharsets.UTF_8);
            storedFieldVisitor.stringField(fieldInfo, value);
        }
    }

    @Override
    public void checkIntegrity() throws IOException {
        delegate.checkIntegrity();

        // When is this called? Should we check our own files' checksum here as well?
    }

    /**
     * Called by Lucene on a merge instance when the merge is done.
     *
     * Our merge instance shares our files, so there is nothing of our own to release,
     * but the delegate's merge instance may hold resources it needs to release.
     */
    @Override
    public void finishMerge() throws IOException {
        delegate.finishMerge();
    }

    @Override
    public void close() throws IOException {
        // Close our files
        _docIndexFile.close();
        _valueIndexFile.close();
        _blockIndexFile.close();
        _blocksFile.close();

        // Let the delegate close its files.
        delegate.close();
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "(" + delegate.toString() + ")";
    }

    /**
     * Create a content store reader for this segment.
     *
     * The returned reader is not thread-safe and shouldn't be stored.
     * A single thread may use it for reading from this segment. It
     * can then be discarded.
     *
     * @return content store segment reader
     */
    public synchronized ContentStoreSegmentReader contentStore() {
        // NOTE: this method is synchronized because IndexInput.clone() is not thread-safe!
        //       so if multiple threads could call this method simultaneously, disaster could strike.
        return new ContentStoreSegmentReaderImpl();
    }

    private class ContentStoreSegmentReaderImpl implements ContentStoreSegmentReader {

        // Buffer for decoding blocks. Automatically reallocated if needed.
        byte[] decodedValue;

        // Clones of the various file handles, so we can reposition them without
        // causing problems. Cloned IndexInputs don't need to be closed.
        private final IndexInput docIndexFile = _docIndexFile.clone();
        private final IndexInput valueIndexFile = _valueIndexFile.clone();
        private final IndexInput blockIndexFile = _blockIndexFile.clone();
        private final IndexInput blocksFile = _blocksFile.clone();

        /**
         * Get the field value as bytes.
         *
         * @param docId     document id
         * @param luceneField field to get
         * @return field value as bytes, or null if no value
         */
        @Override
        public byte[] getBytes(int docId, String luceneField) {
            try {
                // Find the value length in characters, and position the valueIndex file pointer
                // to read the rest of the information we need: where to find the block indexes
                // and where the blocks start.
                final int valueLengthChar = findValueLengthChar(docId, luceneField);
                if (valueLengthChar == 0)
                    return null; // no value stored for this document

                int startChar = 0;
                int endChar = valueLengthChar;

                ContentStoreBlockCodec blockCodec = ContentStoreBlockCodec.fromCode(valueIndexFile.readByte());
                final long blockIndexOffset = valueIndexFile.readLong();
                final long blocksOffset = valueIndexFile.readLong();

                // Determine what blocks we'll need
                final int firstBlockNeeded = 0;
                final int lastBlockNeeded = (endChar - 1) / blockSizeChars;
                final int numBlocksNeeded = lastBlockNeeded - firstBlockNeeded + 1;

                // Determine where our first block starts, and position blockindex file
                // to start reading subsequent after-block positions
                int blockStartOffset = findBlockStartOffset(blockIndexOffset, blocksOffset, firstBlockNeeded);

                // Try to make sure we have a large enough buffer available
                long decodeBufferLengthLong = (long) valueLengthChar * BlackLabStoredFieldsReader.UTF8_MAX_BYTES_PER_CHAR
                        + BlackLabStoredFieldsReader.ESTIMATED_DECODE_OVERHEAD;
                if (decodeBufferLengthLong > Constants.JAVA_MAX_ARRAY_SIZE)
                    decodeBufferLengthLong = Constants.JAVA_MAX_ARRAY_SIZE;
                final int decodeBufferLength = (int) decodeBufferLengthLong;
                if (decodedValue == null || decodedValue.length < decodeBufferLength)
                    decodedValue = new byte[decodeBufferLength];

                int decodedOffset = 0; // write position in the decodedValue buffer
                int numBlocksRead = 0;
                try (ContentStoreBlockCodec.Decoder decoder = blockCodec.getDecoder()) {
                    while (numBlocksRead < numBlocksNeeded) {

                        // Read a block and decompress it.
                        final int blockEndOffset = blockIndexFile.readInt();
                        final int blockSizeBytes = blockEndOffset - blockStartOffset;

                        int decodedSize = -1;
                        while (decodedSize < 0) {
                            decodedSize = readAndDecodeBlock(blockSizeBytes, decoder, decodedValue, decodedOffset);
                            if (decodedSize < 0) {
                                // Not enough buffer space. Reallocate and try again (up to a point).
                                final int availableSpace = decodedValue.length - decodedOffset;
                                if (availableSpace > BlackLabStoredFieldsReader.MAX_DECODE_BUFFER_LENGTH)
                                    throw new IOException("Insufficient buffer space for decoding block, even at max (" + BlackLabStoredFieldsReader.MAX_DECODE_BUFFER_LENGTH
                                            + ")");
                                // Double the available space for the remaining blocks (probably always just 1 block)
                                final int blocksLeftToRead = numBlocksNeeded - numBlocksRead;
                                int newLength = decodedOffset + blocksLeftToRead * availableSpace * 2;
                                decodedValue = Arrays.copyOf(decodedValue, newLength);
                            }
                        }
                        decodedOffset += decodedSize;

                        // Update variables to read the next block
                        blockStartOffset = blockEndOffset;
                        numBlocksRead++;
                    }
                }
                // Copy result to a new array of the right size
                return Arrays.copyOf(decodedValue, decodedOffset);
            } catch (IOException e) {
                throw new InvalidIndex(e);
            }
        }

        private int findBlockStartOffset(long blockIndexOffset, long blocksOffset, int blockNumber)
                throws IOException {
            int blockStartOffset;
            if (blockNumber == 0) {
                // Start of the first block is always 0. We don't store that.
                blockStartOffset = 0;
                blockIndexFile.seek(blockIndexOffset);
                blocksFile.seek(blocksOffset);
            } else {
                // Start of block n is end of block n-1; read it from the block index file.
                blockIndexFile.seek(blockIndexOffset + (long) (blockNumber - 1) * BlackLabStoredFieldsReader.BLOCKINDEX_RECORD_SIZE);
                blockStartOffset = blockIndexFile.readInt();
                blocksFile.seek(blocksOffset + blockStartOffset);
            }
            return blockStartOffset;
        }

        /**
         * Get part of the field value.
         *
         * If startChar or endChar are larger than <code>value.length()</code>, they will be clamped to that value.
         *
         * @param docId document id
         * @param luceneField field to get
         * @param startChar first character to get. Must be zero or greater.
         * @param endChar character after the last character to get, or -1 for <code>value.length()</code>.
         * @return requested part, or null if we don't have a value for this document
         */
        private String getValueSubstring(int docId, String luceneField, int startChar, int endChar) {
            try {
                // Find the value length in characters, and position the valueIndex file pointer
                // to read the rest of the information we need: where to find the block indexes
                // and where the blocks start.
                final int valueLengthChar = findValueLengthChar(docId, luceneField);
                if (valueLengthChar == 0)
                    return null; // no value stored for this document

                if (startChar < 0)
                    throw new IllegalArgumentException("Illegal startChar value, must be >= 0: " + startChar);
                if (endChar < -1)
                    throw new IllegalArgumentException("Illegal endChar value, must be >= -1: " + endChar);
                if (endChar != -1 && startChar > endChar)
                    throw new IllegalArgumentException("Illegal startChar/endChar values, startChar > endChar: " +
                            startChar + "-" + endChar);
                if (startChar > valueLengthChar)
                    startChar = valueLengthChar;
                if (endChar == -1 || endChar > valueLengthChar)
                    endChar = valueLengthChar;

                ContentStoreBlockCodec blockCodec = ContentStoreBlockCodec.fromCode(valueIndexFile.readByte());
                final long blockIndexOffset = valueIndexFile.readLong();
                final long blocksOffset = valueIndexFile.readLong();

                // Determine what blocks we'll need
                final int firstBlockNeeded = startChar / blockSizeChars;
                final int lastBlockNeeded = (endChar - 1) / blockSizeChars;
                final int numBlocksNeeded = lastBlockNeeded - firstBlockNeeded + 1;

                // Determine where our first block starts, and position blockindex file
                // to start reading subsequent after-block positions
                int blockStartOffset = findBlockStartOffset(blockIndexOffset, blocksOffset, firstBlockNeeded);

                // Try to make sure we have a large enough buffer available
                final int decodeBufferLength = blockSizeChars * BlackLabStoredFieldsReader.UTF8_MAX_BYTES_PER_CHAR
                        + BlackLabStoredFieldsReader.ESTIMATED_DECODE_OVERHEAD;
                if (decodedValue == null || decodedValue.length < decodeBufferLength)
                    decodedValue = new byte[decodeBufferLength];

                StringBuilder result = new StringBuilder();
                int decodedOffset = 0; // write position in the decodedValue buffer (always 0 here)
                int numBlocksRead = 0;
                try (ContentStoreBlockCodec.Decoder decoder = blockCodec.getDecoder()) {
                    while (numBlocksRead < numBlocksNeeded) {

                        // Read a block and decompress it.
                        final int blockEndOffset = blockIndexFile.readInt();
                        final int blockSizeBytes = blockEndOffset - blockStartOffset;
                        int decodedSize = -1;
                        while (decodedSize < 0) {
                            decodedSize = readAndDecodeBlock(blockSizeBytes, decoder, decodedValue, decodedOffset);
                            if (decodedSize < 0) {
                                // Not enough buffer space. Reallocate and try again (up to a point).
                                final int availableSpace = decodedValue.length - decodedOffset;
                                if (availableSpace > BlackLabStoredFieldsReader.MAX_DECODE_BUFFER_LENGTH)
                                    throw new IOException("Insufficient buffer space for decoding block, even at max (" +
                                            BlackLabStoredFieldsReader.MAX_DECODE_BUFFER_LENGTH + ")");
                                // Double the buffer space
                                int newLength = decodedValue.length * 2;
                                decodedValue = new byte[newLength];
                            }
                        }
                        String blockDecompressed = new String(decodedValue, 0, decodedSize, StandardCharsets.UTF_8);

                        // Append the content we need to the result.
                        if (numBlocksRead == 0) {
                            // First block. Only take the part we need.
                            int currentBlockCharOffset = firstBlockNeeded * blockSizeChars;
                            if (numBlocksNeeded == 1) {
                                // This is the only block we need. Take the requested part from the middle.
                                result.append(blockDecompressed, startChar - currentBlockCharOffset,
                                        endChar - currentBlockCharOffset);
                            } else {
                                // We'll need more blocks. Take part at the end.
                                result.append(blockDecompressed, startChar - currentBlockCharOffset,
                                        blockSizeChars);
                            }
                        } else if (numBlocksRead == numBlocksNeeded - 1) {
                            // Last block. Take the part we need from the beginning.
                            int currentBlockCharOffset = (firstBlockNeeded + numBlocksRead) * blockSizeChars;
                            result.append(blockDecompressed, 0, endChar - currentBlockCharOffset);
                        } else {
                            // Middle block. Append the whole thing.
                            result.append(blockDecompressed);
                        }

                        // Update variables to read the next block
                        blockStartOffset = blockEndOffset;
                        numBlocksRead++;
                    }
                }
                return result.toString();
            } catch (IOException e) {
                throw new InvalidIndex(e);
            }
        }

        int readAndDecodeBlock(int blockSizeBytes, ContentStoreBlockCodec.Decoder decoder, byte[] buffer, int offset)
                throws IOException {
            // Read block (file is already positioned)
            byte[] block = new byte[blockSizeBytes];
            blocksFile.readBytes(block, 0, blockSizeBytes);

            // Decode block into buffer
            int maxLength = buffer.length - offset;
            return decoder.decode(block, 0, blockSizeBytes, buffer, offset, maxLength);
        }

        /**
         * Finds the length in characters of a stored value.
         *
         * Also positions the valueIndexFile pointer to just after the doc length,
         * from which we can continue reading information about the value (such as where
         * to find the actual value itself).
         *
         * @param docId document id
         * @param luceneField field to get length for
         * @return length of the value in characters
         */
        private int findValueLengthChar(int docId, String luceneField) throws IOException {
            // What's the id of the field that is references in the value index file?
            int fieldId = contentStoreFieldIndexes.get(luceneField);

            // Find the document
            docIndexFile.seek(docIndexFileOffset + (long) docId * BlackLabStoredFieldsReader.DOCINDEX_RECORD_SIZE);
            int valueIndexOffset = docIndexFile.readInt();
            byte numberOfContentStoreFields = docIndexFile.readByte();

            // Find the correct field in this document
            int i = 0;
            while (i < numberOfContentStoreFields) {
                valueIndexFile.seek(valueIndexOffset + (long) i * BlackLabStoredFieldsReader.VALUEINDEX_RECORD_SIZE);
                byte thisFieldId = valueIndexFile.readByte();
                if (thisFieldId == fieldId)
                    break;
                i++;
            }
            if (i == numberOfContentStoreFields)
                return 0;

            // Read document length, where to find the block indexes and where the blocks start.
            return valueIndexFile.readInt();
        }

        /**
         * Get several parts of the field value.
         *
         * @param docId document id
         * @param luceneField field to get
         * @param start positions of the first character to get. Must all be zero or greater.
         * @param end positions of the character after the last character to get, or -1 for <code>value.length()</code>.
         * @return requested parts
         */
        @Override
        public String[] getValueSubstrings(int docId, String luceneField, int[] start, int[] end) {
            if (start.length != end.length)
                throw new IllegalArgumentException("Different numbers of starts and ends provided: " + start.length + ", " + end.length);
            // OPT: we could optimize this to avoid reading blocks twice!
            //   easiest is to determine the lowest start and highest end, read the entire document part,
            //   then cut the snippets from that. More efficient is to figure out exactly which blocks we
            //   need, retrieve those, then cut the snippets.
            String[] results = new String[start.length];
            for (int i = 0; i < start.length; i++) {
                results[i] = getValueSubstring(docId, luceneField, start[i], end[i]);
            }
            return results;
        }
    }
}
