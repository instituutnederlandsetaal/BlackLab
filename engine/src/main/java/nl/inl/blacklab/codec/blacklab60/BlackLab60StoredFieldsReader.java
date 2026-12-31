package nl.inl.blacklab.codec.blacklab60;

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
public class BlackLab60StoredFieldsReader extends BlackLabStoredFieldsReader {

    public BlackLab60StoredFieldsReader(Directory directory, SegmentInfo segmentInfo, IOContext ioContext, FieldInfos fieldInfos,
            StoredFieldsReader delegate, String delegateFormatName)
            throws IOException {
        super(BlackLab60StoredFieldsFormat.NAME, BlackLab60StoredFieldsFormat.VERSION_START,
                BlackLab60StoredFieldsFormat.VERSION_CURRENT, directory, segmentInfo, ioContext, fieldInfos,
                delegate, delegateFormatName, false);
    }

    private BlackLab60StoredFieldsReader(BlackLab60StoredFieldsReader original, StoredFieldsReader delegate) {
        super(original, delegate);
    }

    @Override
    public StoredFieldsReader clone() {
        // Share our open files instead of reopening them; Lucene never closes clones.
        return new BlackLab60StoredFieldsReader(this, delegate.clone());
    }

    @Override
    public StoredFieldsReader getMergeInstance() throws IOException {

        // For now we don't have a merging-optimized version of this class,
        // but maybe in the future.

        StoredFieldsReader mergeInstance = delegate.getMergeInstance();
        if (mergeInstance != delegate) {
            // The delegate has a specific merge instance (i.e. didn't return itself).
            // Create a new instance with the new delegate and return that.
            return new BlackLab60StoredFieldsReader(this, mergeInstance);
        }
        return this;
    }

}
