package nl.inl.util.fileprocessor;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.Charset;

import org.apache.commons.io.input.BOMInputStream;

import nl.inl.util.UnicodeStream;

public class FileReferenceInputStream implements FileReference {

    String path;

    BOMInputStream is;

    File assocFile;

    FileReferenceInputStream(String path, InputStream is, File assocFile) {
        this.path = path;
        this.is = UnicodeStream.wrap(is);
        this.assocFile = assocFile;
    }

    @Override
    public String getPath() {
        return path;
    }

    @Override
    public long getSize() {
        // We don't know the size of an InputStream, so return a large number to avoid
        // processing too many files simultanteously, exhausting memory.
        // This is a bit of a hack, but it works for now.
        // (in multi-threaded indexing, InputStreams are read into byte arrays, so we won't end up here,
        //  we'll know the exact size)
        return SOME_LARGE_FILE_SIZE;
    }

    @Override
    public FileReference withCreateReader() {
        // NOTE: This only works if you haven't read from the InputStream yet!
        return FileReference.readIntoMemoryFromTextualInputStream(path, is, assocFile);
    }

    @Override
    public InputStream getSinglePassInputStream() {
        return is;
    }

    @Override
    public File getAssociatedFile() {
        return assocFile;
    }

    @Override
    public Charset getCharSet() {
        return UnicodeStream.getCharset(is);
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[" + getPath() + "]";
    }
}
