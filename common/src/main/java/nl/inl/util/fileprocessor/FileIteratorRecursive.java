package nl.inl.util.fileprocessor;

import java.util.NoSuchElementException;

/** Iterate over a list of files recursively, that is, descending into archives if applicable. */
public class FileIteratorRecursive extends FileIteratorAbstract {

    private final FileIterator sourceIterator;

    /** Iterator over the current source entry (e.g. an embedded archive); closed when exhausted. */
    private FileIterator subIterator;

    private FileReference lookahead;

    public FileIteratorRecursive(FileIterator source) {
        super(source.settings());
        sourceIterator = source;
        try {
            lookAhead();
        } catch (RuntimeException | Error e) {
            close();
            throw e;
        }
    }

    private void lookAhead() {
        lookahead = null;
        while (true) {
            if (subIterator != null) {
                if (subIterator.hasNext()) {
                    lookahead = subIterator.next();
                    return;
                }
                closeSubIterator();
            }
            if (!sourceIterator.hasNext())
                return;
            subIterator = FileIterator.fileReferenceToFileIterator(sourceIterator.next(), settings());
        }
    }

    private void closeSubIterator() {
        FileIterator it = subIterator;
        subIterator = null;
        it.close();
    }

    @Override
    public boolean hasNext() {
        return lookahead != null;
    }

    @Override
    public FileReference next() {
        if (lookahead == null)
            throw new NoSuchElementException("No more files");
        FileReference result = lookahead;
        lookAhead();
        return result;
    }

    @Override
    public void close() {
        try {
            if (subIterator != null)
                closeSubIterator();
        } finally {
            sourceIterator.close();
        }
    }

}
