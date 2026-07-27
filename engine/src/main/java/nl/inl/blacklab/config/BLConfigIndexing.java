package nl.inl.blacklab.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import nl.inl.blacklab.search.BlackLabIndexWriter;
import nl.inl.util.DownloadCache;

public class BLConfigIndexing {
    static final Logger logger = LogManager.getLogger(BLConfigIndexing.class);

    int numberOfThreads = 6;

    /** Maximum combined size of input files being indexed concurrently, in MiB. null means automatic. */
    private Integer maxSumInputFileSizeMb = null;

    int maxNumberOfIndicesPerUser = 10;

    /** Max tokens for a private user index, default 100M **/
    private long userIndexMaxTokenCount = 100_000_000;

    /** What to do if a document already exists in the index (i.e. has the same persistent identifier):
     * fail (default), replace (i.e. upsert) or skip?
     */
    BlackLabIndexWriter.IfDocumentExists ifDocumentExists = BlackLabIndexWriter.IfDocumentExists.FAIL;

    /** Lucene indexing buffer size in MB. */
    double ramBufferSizeMB = 150;

    /** Should inline tags and relations be indexed case- and accent-sensitive?
     * This used to be the default, but we've switched over to case-insensitive
     * indexing by default.
     */
    boolean relationsSensitive = false;

    /** Maximum length of a token value (i.e. a word), or 0 for no limit.
     * Note that Lucene has a hard limit of 32766 characters for a term;
     * values longer than that will cause an error.
     */
    int maxValueLength = 0;

    boolean downloadAllowed = false;
    
    String downloadCacheDir = null;
    
    int downloadCacheSizeMegs = 100;
    
    int downloadCacheMaxFileSizeMegs = 100;
    
    int zipFilesMaxOpen = 10;

    @Deprecated
    public void setMaxMetadataValuesToStore(@SuppressWarnings("unused") int maxMetadataValuesToStore) {
        // IGNORED, removed setting that may still linger in older config files.
        logger.warn("Ignoring deprecated setting 'maxMetadataValuesToStore'. Please remove this setting from blacklab[-server].yaml.");
    }

    public DownloadCache.Config downloadCacheConfig() {
        return new DownloadCache.Config() {
            @Override
            public boolean isDownloadAllowed() {
                return BLConfigIndexing.this.isDownloadAllowed();
            }

            @Override
            public String getDir() {
                return getDownloadCacheDir();
            }

            @Override
            public long getSize() {
                return getDownloadCacheSizeMegs() * 1_000_000L;
            }

            @Override
            public long getMaxFileSize() {
                return getDownloadCacheMaxFileSizeMegs() * 1_000_000L;
            }
        };
    }

    public boolean isDownloadAllowed() {
        return downloadAllowed;
    }

    @SuppressWarnings("unused")
    public void setDownloadAllowed(boolean downloadAllowed) {
        this.downloadAllowed = downloadAllowed;
    }

    public String getDownloadCacheDir() {
        return downloadCacheDir;
    }

    @SuppressWarnings("unused")
    public void setDownloadCacheDir(String downloadCacheDir) {
        this.downloadCacheDir = downloadCacheDir;
    }

    public int getDownloadCacheSizeMegs() {
        return downloadCacheSizeMegs;
    }

    @SuppressWarnings("unused")
    public void setDownloadCacheSizeMegs(int downloadCacheSizeMegs) {
        this.downloadCacheSizeMegs = downloadCacheSizeMegs;
    }

    public int getDownloadCacheMaxFileSizeMegs() {
        return downloadCacheMaxFileSizeMegs;
    }

    @SuppressWarnings("unused")
    public void setDownloadCacheMaxFileSizeMegs(int downloadCacheMaxFileSizeMegs) {
        this.downloadCacheMaxFileSizeMegs = downloadCacheMaxFileSizeMegs;
    }

    public int getZipFilesMaxOpen() {
        return zipFilesMaxOpen;
    }

    @SuppressWarnings("unused")
    public void setZipFilesMaxOpen(int zipFilesMaxOpen) {
        this.zipFilesMaxOpen = zipFilesMaxOpen;
    }

    public int getNumberOfThreads() {
        return numberOfThreads;
    }

    @SuppressWarnings("unused")
    public void setNumberOfThreads(int numberOfThreads) {
        this.numberOfThreads = numberOfThreads;
    }

    public int getMaxSumInputFileSizeMb() {
        if (maxSumInputFileSizeMb != null)
            return maxSumInputFileSizeMb;

        // Determine a safe maximum for maxSumInputFileSizeMb
        long heapMb = Runtime.getRuntime().maxMemory() / 1024 / 1024;
        // Always leave some headroom for other things (Lucene, etc.) so we don't run out of memory
        final int HEAP_OVERHEAD_MB = 2048;
        // File to memory size factor for indexing
        // (i.e. 1 MiB of input file size should not use more than ~20 MiB of heap memory)
        final int INPUT_FILE_SIZE_MEMORY_MULTIPLIER = 20;
        long automaticLimit = Math.max(0, heapMb - HEAP_OVERHEAD_MB) / INPUT_FILE_SIZE_MEMORY_MULTIPLIER;
        return (int)Math.min(Integer.MAX_VALUE, automaticLimit);
    }

    @SuppressWarnings("unused")
    public void setMaxSumInputFileSizeMb(Integer maxSumInputFileSizeMb) {
        if (maxSumInputFileSizeMb != null && maxSumInputFileSizeMb < 0)
            throw new IllegalArgumentException("maxSumInputFileSizeMb must be >= 0");
        this.maxSumInputFileSizeMb = maxSumInputFileSizeMb;

    public double getRamBufferSizeMB() {
        return ramBufferSizeMB;
    }

    @SuppressWarnings("unused")
    public void setRamBufferSizeMB(double ramBufferSizeMB) {
        if (!Double.isFinite(ramBufferSizeMB) || ramBufferSizeMB <= 0)
            throw new IllegalArgumentException("ramBufferSizeMB must be finite and > 0");
        this.ramBufferSizeMB = ramBufferSizeMB;
    }

    public double getRamBufferSizeMB() {
        return ramBufferSizeMB;
    }

    @SuppressWarnings("unused")
    public void setRamBufferSizeMB(double ramBufferSizeMB) {
        if (!Double.isFinite(ramBufferSizeMB) || ramBufferSizeMB <= 0)
            throw new IllegalArgumentException("ramBufferSizeMB must be finite and > 0");
        this.ramBufferSizeMB = ramBufferSizeMB;
    }

    public int getMaxNumberOfIndicesPerUser() {
        return maxNumberOfIndicesPerUser;
    }

    @SuppressWarnings("unused")
    public void setMaxNumberOfIndicesPerUser(int maxNumberOfIndicesPerUser) {
        if (maxNumberOfIndicesPerUser < 0)
            maxNumberOfIndicesPerUser = Integer.MAX_VALUE;
        this.maxNumberOfIndicesPerUser = maxNumberOfIndicesPerUser;
    }

    @SuppressWarnings("unused")
    public void setUserIndexMaxTokenCount(int maxTokenCount) {
        this.userIndexMaxTokenCount = maxTokenCount;
    }

    public long getUserIndexMaxTokenCount() {
        return this.userIndexMaxTokenCount;
    }

    public boolean isRelationsSensitive() {
        return relationsSensitive;
    }

    @SuppressWarnings("unused")
    public void setRelationsSensitive(boolean relationsSensitive) {
        this.relationsSensitive = relationsSensitive;
    }

    public int getMaxValueLength() {
        return maxValueLength;
    }

    @SuppressWarnings("unused")
    public void setMaxValueLength(int maxValueLength) {
        if (maxValueLength < 0) {
            throw new IllegalArgumentException("maxValueLength must be >= 0");
        }
        this.maxValueLength = maxValueLength;
    }

    public BlackLabIndexWriter.IfDocumentExists getIfDocumentExists() {
        return this.ifDocumentExists;
    }

    public void setIfDocumentExists(BlackLabIndexWriter.IfDocumentExists ifDocumentExists) {
        this.ifDocumentExists = ifDocumentExists;
    }
}
