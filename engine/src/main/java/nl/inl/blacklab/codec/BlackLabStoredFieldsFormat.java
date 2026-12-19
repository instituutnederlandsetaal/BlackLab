package nl.inl.blacklab.codec;

import java.io.IOException;

import org.apache.lucene.codecs.StoredFieldsFormat;
import org.apache.lucene.index.FieldInfos;
import org.apache.lucene.index.SegmentInfo;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.IOContext;

public abstract class BlackLabStoredFieldsFormat extends StoredFieldsFormat {
    /** Every file extension will be prefixed with this to indicate it is part of the content store. */
    private static final String EXT_PREFIX = "blcs.";

    /** Extension for the fields file, that stores block size and Lucene fields with a CS. */
    public static final String FIELDS_EXT = EXT_PREFIX + "fields";

    /** Extension for the docindex file. */
    public static final String DOCINDEX_EXT = EXT_PREFIX + "docindex";

    /** Extension for the valueindex file. */
    public static final String VALUEINDEX_EXT = EXT_PREFIX + "valueindex";

    /** Extension for the blockindex file. */
    public static final String BLOCKINDEX_EXT = EXT_PREFIX + "blockindex";

    /** Extension for the blocks file. */
    public static final String BLOCKS_EXT = EXT_PREFIX + "blocks";

    /**
     * Default uncompressed block size (in characters) for the values files.
     * With 8K blocks, compressed blocks should be around 2K, which gives a
     * decent chance that only a single disk block / memory page is needed.
     * [TESTING 64K for improved indexing speed]
     */
    public static final int DEFAULT_BLOCK_SIZE_CHARS = 64 * 1024; //8 * 1024;

    @Override
    public abstract BlackLabStoredFieldsReader fieldsReader(Directory directory, SegmentInfo si, FieldInfos fn, IOContext context)
            throws IOException;
}
