package nl.inl.blacklab.codec.blacklab50;

import java.io.IOException;

import org.apache.lucene.codecs.StoredFieldsReader;
import org.apache.lucene.index.FieldInfos;
import org.apache.lucene.index.SegmentInfo;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.IOContext;

import nl.inl.blacklab.codec.BlackLabStoredFieldsReader;

/**
 * Provides random access to values stored as a content store.
 * Delegates non-content-store reads to the default implementation.
 */
public class BlackLab50StoredFieldsReader extends BlackLabStoredFieldsReader {

    public BlackLab50StoredFieldsReader(Directory directory, SegmentInfo segmentInfo, IOContext ioContext, FieldInfos fieldInfos,
            StoredFieldsReader delegate, String delegateFormatName)
            throws IOException {
        super(BlackLab50StoredFieldsFormat.NAME, BlackLab50StoredFieldsFormat.VERSION_START,
                BlackLab50StoredFieldsFormat.VERSION_CURRENT, directory, segmentInfo, ioContext, fieldInfos,
                delegate, delegateFormatName, false);
    }

    private BlackLab50StoredFieldsReader(BlackLab50StoredFieldsReader original, StoredFieldsReader delegate) {
        super(original, delegate);
    }

    @Override
    public StoredFieldsReader clone() {
        // Share our open files instead of reopening them; Lucene never closes clones.
        return new BlackLab50StoredFieldsReader(this, delegate.clone());
    }

    @Override
    public StoredFieldsReader getMergeInstance() throws IOException {

        // For now we don't have a merging-optimized version of this class,
        // but maybe in the future.

        StoredFieldsReader mergeInstance = delegate.getMergeInstance();
        if (mergeInstance != delegate) {
            // The delegate has a specific merge instance (i.e. didn't return itself).
            // Create a new instance with the new delegate and return that.
            return new BlackLab50StoredFieldsReader(this, mergeInstance);
        }
        return this;
    }

}
