package nl.inl.blacklab.exceptions;

/**
 * Thrown when there was an error indexing a file.
 *
 * For example, if the file is malformed in some way (i.e. not
 * well-formed XML).
 */
public class ErrorIndexingFile extends RuntimeException {

    String file;

    public ErrorIndexingFile() {
        super();
    }

    public ErrorIndexingFile(String message, Throwable cause, String file) {
        super(message, cause);
        this.file = file;
    }

    public static ErrorIndexingFile wrap(Exception e, String file) {
        if (e instanceof ErrorIndexingFile) {
            if (((ErrorIndexingFile) e).getFile() == null)
                ((ErrorIndexingFile) e).setFile(file);
            return (ErrorIndexingFile) e;
        } else {
            return new ErrorIndexingFile(e.getMessage(), e, file);
        }
    }

    public static ErrorIndexingFile wrap(Exception e) {
        if (e instanceof ErrorIndexingFile)
            return (ErrorIndexingFile) e;
        else
            return new ErrorIndexingFile(e.getMessage(), e);
    }

    public void setFile(String file) {
        this.file = file;
    }

    public ErrorIndexingFile(String message, Throwable cause) {
        super(message, cause);
    }

    public ErrorIndexingFile(String message) {
        super(message);
    }

    public ErrorIndexingFile(Throwable cause) {
        super(cause);
    }

    @Override
    public String getMessage() {
        return super.getMessage() + (file != null ? " (while reading: " + file + ")" : "");
    }

    public String getFile() {
        return file;
    }
}
