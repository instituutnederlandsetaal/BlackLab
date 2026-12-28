package nl.inl.blacklab.index;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.locks.ReentrantLock;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.DocumentStoredFieldVisitor;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.join.QueryBitSetProducer;
import org.apache.lucene.search.join.ToChildBlockJoinQuery;
import org.jspecify.annotations.NonNull;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import nl.inl.blacklab.exceptions.ErrorIndexingFile;
import nl.inl.blacklab.search.BlackLabIndexWriter;
import nl.inl.blacklab.search.indexmetadata.MetadataField;
import nl.inl.util.StringUtil;

/**
 * Proxy for an IndexWriter object.
 * <p>
 * Knows how to ensure PID uniqueness, and how to handle fragments when deleting documents.
 */
public class BLIndexWriterProxy implements Closeable {

    protected final BlackLabIndexWriter index;

    protected final IndexWriter indexWriter;

    /** Which field, if any, contains our persistent identifiers. Otherwise null.
     * Lazily initialized on first use; only access through getPidFieldName().
     */
    private volatile String pidFieldName;

    /** Have we looked for the pid field name? If true and pidFieldName is null, there is no pid field, don't look again. */
    private volatile boolean pidFieldNameInitialized = false;

    /** All persistent identifier field values in this index so far.
     * Lazily initialized on first use.
     */
    private Set<String> usedPids = null;

    /** Guards usedPids. */
    private final Object usedPidsLock = new Object();

    /** Number of lock stripes used to serialize adding/updating documents with the same pid. */
    private static final int PID_LOCK_STRIPES = 256;

    /**
     * Locks that serialize checking and writing documents with the same pid (striped by pid hash).
     * This keeps add-or-update atomic per pid, while documents with different pids can be written
     * to the IndexWriter concurrently.
     */
    private final ReentrantLock[] pidLocks = new ReentrantLock[PID_LOCK_STRIPES];

    public BLIndexWriterProxy(IndexWriter indexWriter, BlackLabIndexWriter index) {
        this.index = index;
        this.indexWriter = indexWriter;
        for (int i = 0; i < PID_LOCK_STRIPES; i++)
            pidLocks[i] = new ReentrantLock();
    }

    private String getPidFieldName() {
        if (!pidFieldNameInitialized) {
            // Benign race: concurrent threads may look up the same value
            MetadataField pidField = index.metadata().metadataFields().pidField();
            pidFieldName = pidField == null ? null : pidField.name();
            pidFieldNameInitialized = true;
        }
        return pidFieldName;
    }

    /** Get the PID for this document, if the index has a PID field.
     * <p>
     * Used to check for duplicates when adding documents to the index.
     *
     * @param document the document
     * @return the PID term, or null if no PID field is configured or this is a fragment
     */
    private String getPidTerm(BLInputDocument document) {
        if (document.getDocType() == BLInputDocument.DocType.FRAGMENT)
            return null; // this is a fragment, don't check for duplicates
        String pidFieldName = getPidFieldName();
        if (pidFieldName == null)
            throw new ErrorIndexingFile("Missing pid field name");
        String pid = document.get(pidFieldName);
        if (pid == null) {
            throw new ErrorIndexingFile("Document has no persistent identifier (pidField '" + pidFieldName +
                    "'). Document: " + document);
        }
        // lowercase, remove accents
        return StringUtil.desensitize(pid);
    }

    public void addDocuments(List<BLInputDocument> documents) throws IOException {
        List<Document> docs = luceneDocs(documents);
        // Do we have a doc type field?
        // Do we have a persistent identifier (pid)? If yes, ensure it only occurs once in the corpus.
        if (getPidFieldName() != null) {
            // We have a pid; if any already exist in the index; update the document instead of adding.
            List<String> pidTerms = new ArrayList<>(documents.size());
            for (BLInputDocument document : documents) {
                String pidTerm = getPidTerm(document);
                if (pidTerm != null)
                    pidTerms.add(pidTerm);
            }
            BlackLabIndexWriter.IfDocumentExists ifDocumentExists = index.getIfDocumentExists();
            addOrUpdate(docs, pidTerms, ifDocumentExists);
        } else {
            // We don't have a pid. Just add the documents.
            indexWriter.addDocuments(docs);
        }
    }

    public IndexWriter getWriter() {
        return indexWriter;
    }

    public void deleteDocuments(Query q) throws IOException {
        if (index.metadataFields().anyOccurInFragments()) {
            // We have fragments in this index, so we need to delete all fragments of the matching documents as well.
            indexWriter.deleteDocuments(BLIndexWriterProxy.getFragmentsDeleteQuery(q));
        } else {
            // No need for fragment-aware deletion; just delete the document(s) matching the query
            indexWriter.deleteDocuments(q);
        }
    }

    public long updateDocuments(Query q, List<BLInputDocument> documents, boolean ignoreFragments) throws IOException {
        if (!ignoreFragments && index.metadataFields().anyOccurInFragments()) {
            // We have fragments in this index, so we need to delete all fragments of the matching documents as well.
            return indexWriter.updateDocuments(BLIndexWriterProxy.getFragmentsDeleteQuery(q), luceneDocs(documents));
        } else {
            // No need for fragment-aware deletion; just delete the document(s) matching the query
            return indexWriter.updateDocuments(q, luceneDocs(documents));
        }
    }

    /**
     * Atomically add or update document (or skip/fail, depending on config).
     * <p>
     * Atomicity is per pid: documents with the same pid are processed one at a time,
     * documents with different pids may be added concurrently.
     */
    private void addOrUpdate(List<Document> docs, List<String> pidTerms,
            BlackLabIndexWriter.IfDocumentExists ifDocumentExists) throws IOException {
        // Lock stripes in a fixed order to avoid deadlocks
        Set<Integer> stripes = new TreeSet<>();
        for (String pidTerm: pidTerms)
            stripes.add(Math.floorMod(pidTerm.hashCode(), PID_LOCK_STRIPES));
        List<ReentrantLock> locked = new ArrayList<>(stripes.size());
        try {
            for (int stripe: stripes) {
                ReentrantLock lock = pidLocks[stripe];
                lock.lock();
                locked.add(lock);
            }
            addOrUpdateWhileLocked(docs, pidTerms, ifDocumentExists);
        } finally {
            for (ReentrantLock lock: locked)
                lock.unlock();
        }
    }

    private void addOrUpdateWhileLocked(List<Document> docs, List<String> pidTerms,
            BlackLabIndexWriter.IfDocumentExists ifDocumentExists) throws IOException {
        if (hasUsedPid(pidTerms)) {
            // Some already exist; handle according to configuration
            switch (ifDocumentExists) {
            case UPSERT -> indexWriter.updateDocuments(queryFrom(pidTerms), docs);
            case SKIP -> {
                return;
            }
            case FAIL -> throw new ErrorIndexingFile("Document with pid '" + pidTerms +
                    "' already exists in corpus; cannot add it again " +
                    "(ifDocumentExists setting set to 'fail'; set to 'replace' to upsert instead)");
            default -> throw new IllegalArgumentException();
            }
        } else {
            // Not in the index yet; add it now.
            indexWriter.addDocuments(docs);
        }
        synchronized (usedPidsLock) {
            usedPids.addAll(pidTerms);
        }
    }

    private Query queryFrom(List<String> pidTerms) {
        if (pidTerms.size() == 1) {
            return pidTermQuery(pidTerms.get(0));
        } else {
            BooleanQuery.Builder queryBuilder = new BooleanQuery.Builder();
            for (String pidTerm : pidTerms) {
                queryBuilder.add(pidTermQuery(pidTerm), BooleanClause.Occur.SHOULD);
            }
            return queryBuilder.build();
        }
    }

    private @NonNull Query pidTermQuery(String pid) {
        return new TermQuery(new Term(getPidFieldName(), pid));
    }

    private boolean hasUsedPid(List<String> pids) {
        synchronized (usedPidsLock) {
            if (usedPids == null)
                usedPids = findUsedPids();
            for (String pid : pids) {
                if (usedPids.contains(pid))
                    return true;
            }
            return false;
        }
    }

    /** Finds all PIDs currently in the index. */
    private Set<String> findUsedPids() {
        Set<String> pids = new ObjectOpenHashSet<>(getNumberOfDocs());
        String pidFieldName1 = getPidFieldName();
        if (pidFieldName1 != null) {
            // Open a new IndexReader here so we can see the documents that have already been added to the index
            // (but not yet committed).
            try {
                IndexReader reader = getRealtimeIndexReader();
                try {
                    var fields = reader.storedFields();
                    var fieldsToVisit = Collections.singleton(pidFieldName1);

                    for (int i = 0; i < reader.maxDoc(); i++) {
                        var visitor = new DocumentStoredFieldVisitor(fieldsToVisit) {
                            private boolean found = false;

                            @Override
                            public Status needsField(FieldInfo fieldInfo) {
                                if (found)
                                    return Status.STOP;
                                if (fieldsToVisit.contains(fieldInfo.name)) {
                                    found = true;
                                    return Status.YES;
                                }
                                return Status.NO;
                            }
                        };
                        fields.document(i, visitor);
                        var doc = visitor.getDocument();

                        String pid1 = doc.get(pidFieldName1);
                        if (pid1 != null) {
                            pids.add(StringUtil.desensitize(pid1));
                        }
                    }
                } finally {
                    // Our real-time reader may just be the original reader with its reference count incremented if
                    // nothing has changed, so we need to decRef() it here (not close()!) to avoid closing the
                    // underlying index reader. If it was a new reader, decRef() will close it because the reference
                    // count will reach zero.
                    reader.decRef();
                }
            } catch (IOException e) {
                throw new ErrorIndexingFile("Error gathering existing persistent identifiers from index", e);
            }
        }
        return pids;
    }

    /** Get a real-time IndexReader that sees all changes made to the index so far, even if not yet committed.
     * <p>
     * This is necessary to check for existing PIDs when adding documents to the index.
     * Will return a new IndexReader if the index has changed since the last time it was called, or the
     * same IndexReader with its reference count incremented if nothing has changed.
     *
     * @return a real-time IndexReader
     */
    private DirectoryReader getRealtimeIndexReader() throws IOException {
        if (index.reader() instanceof DirectoryReader dr) {
            // Efficiently open a refreshed reader if the index has changed, or return the same reader with its
            // reference count incremented if not.
            DirectoryReader refreshed = DirectoryReader.openIfChanged(dr, indexWriter, true);
            if (refreshed != null)
                return refreshed;
            dr.incRef(); // client will close it, so we need to incRef() here to avoid closing the underlying index reader
            return dr;
        }
        // Some other type of IndexReader; just open a new one. This is slower.
        return DirectoryReader.open(indexWriter);
    }

    /** Get the Lucene documents for a list of BLInputDocuments. */
    private List<Document> luceneDocs(List<BLInputDocument> documents) {
        List<Document> luceneDocs = new ArrayList<>(documents.size());
        for (BLInputDocument document : documents) {
            luceneDocs.add(document.getDocument());
        }
        return luceneDocs;
    }

    @Override
    public void close() throws IOException {
        indexWriter.close();
    }

    public void commit() throws IOException {
        indexWriter.commit();
    }

    public void rollback() throws IOException {
        indexWriter.rollback();
    }

    public boolean isOpen() {
        return indexWriter.isOpen();
    }

    /** Get the delete query to use for an index that includes fragments. */
    private static Query getFragmentsDeleteQuery(Query q) {
        // First, filter the query so it only finds full documents (parents).
        Query fullDocsQuery = BLInputDocument.docTypeQuery(BLInputDocument.DocType.DOCUMENT);
        Query fullDocsOnly =
                new BooleanQuery.Builder()
                        .add(q, BooleanClause.Occur.MUST)
                        .add(fullDocsQuery, BooleanClause.Occur.FILTER)
                        .build();
        // Find the fragments (children) for the matching full documents.
        Query fragments =
                new ToChildBlockJoinQuery(
                        fullDocsOnly,
                        new QueryBitSetProducer(fullDocsQuery));
        // Combine with AND so they are both deleted in one operation.
        return new BooleanQuery.Builder()
                .add(fullDocsOnly, BooleanClause.Occur.SHOULD)
                .add(fragments, BooleanClause.Occur.SHOULD)
                .build();
    }

    public int getNumberOfDocs() {
        return indexWriter.getDocStats().numDocs;
    }

}
