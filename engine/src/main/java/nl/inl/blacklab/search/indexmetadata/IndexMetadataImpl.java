package nl.inl.blacklab.search.indexmetadata;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import jakarta.xml.bind.annotation.XmlAccessType;
import jakarta.xml.bind.annotation.XmlAccessorType;
import jakarta.xml.bind.annotation.XmlTransient;
import nl.inl.blacklab.exceptions.BlackLabException;
import nl.inl.blacklab.exceptions.DocumentFormatNotFound;
import nl.inl.blacklab.exceptions.InvalidIndex;
import nl.inl.blacklab.exceptions.InvalidInputFormatConfig;
import nl.inl.blacklab.forwardindex.AnnotationForwardIndex;
import nl.inl.blacklab.forwardindex.FieldForwardIndex;
import nl.inl.blacklab.index.BLFieldType;
import nl.inl.blacklab.index.BLInputDocument;
import nl.inl.blacklab.index.DocumentFormats;
import nl.inl.blacklab.index.InputFormatInfo;
import nl.inl.blacklab.index.annotated.AnnotatedFieldWriter;
import nl.inl.blacklab.index.annotated.AnnotationWriter;
import nl.inl.blacklab.indexers.config.ConfigAnnotatedField;
import nl.inl.blacklab.indexers.config.ConfigAnnotationGroup;
import nl.inl.blacklab.indexers.config.ConfigCorpus;
import nl.inl.blacklab.indexers.config.ConfigInputFormat;
import nl.inl.blacklab.indexers.config.ConfigLinkedDocument;
import nl.inl.blacklab.indexers.config.ConfigMetadataBlock;
import nl.inl.blacklab.indexers.config.ConfigMetadataField;
import nl.inl.blacklab.indexers.config.ConfigMetadataFieldGroup;
import nl.inl.blacklab.search.BlackLab;
import nl.inl.blacklab.search.BlackLabIndex;
import nl.inl.blacklab.search.BlackLabIndexWriter;
import nl.inl.blacklab.search.results.CorpusSize;
import nl.inl.util.Json;
import nl.inl.util.LuceneUtil;
import nl.inl.util.TimeUtil;

/**
 * Implementation of IndexMetadata, which determines the structure of a BlackLab index. 
 * See {@link IndexMetadata}
 */
@XmlAccessorType(XmlAccessType.FIELD)
@JsonPropertyOrder({
    "custom", "contentViewable", "documentFormat", "versionInfo",
    "metadataFields", "annotatedFields", "documentFormatConfig", "indexFlags"
})
public class IndexMetadataImpl implements IndexMetadataWriter {

    /** What is the current index format? */
    public static final String LATEST_INDEX_FORMAT = "4";

    /** Index flag indicating whether we index relations twice, once with and once without attributes,
     *  and also if attribute names are preceded by RelationUtil.CH_NAME_START.
     *  ("true" if yes, "" if no)
     *  (no is for older pre-release versions of relations indexes; this flag will be removed in the future)
     */
    public static final String IFL_INDEX_RELATIONS_TWICE = "index_relations_twice";

    // Constants for various comon bits of custom information. BlackLab doesn't use these, it just passes them on.
    public static final String KEY_CUSTOM_DISPLAY_NAME = "displayName";
    public static final String KEY_CUSTOM_DESCRIPTION = "description";
    public static final String KEY_CUSTOM_TEXT_DIRECTION = "textDirection";
    public static final String KEY_CUSTOM_UNKNOWN_CONDITION = "unknownCondition";
    public static final String KEY_CUSTOM_UNKNOWN_VALUE = "unknownValue";
    public static final String KEY_CUSTOM_ANNOTATION_GROUPS = "annotationGroups";
    public static final String KEY_CUSTOM_METADATA_FIELD_GROUPS = "metadataFieldGroups";

    public static IndexMetadataImpl deserializeFromJsonJaxb(BlackLabIndex index) {
        try {
            Integer docId = MetadataDocument.getMetadataDocId(index.reader());
            IndexMetadataImpl metadata;
            if (docId == null) {
                // No metadata document found. Instantiate default.
                metadata = new IndexMetadataImpl(index, null);
            } else {
                // Load and deserialize metadata document.
                String json = MetadataDocument.getMetadataJson(index.reader(), docId);
                metadata = Json.getJaxbReader().readValue(
                        new StringReader(json), IndexMetadataImpl.class);
                metadata.fixAfterDeserialization(index, docId);
            }
            return metadata;
        } catch (IOException e) {
            throw new InvalidIndex(e);
        }
    }

    public static IndexMetadataImpl create(BlackLabIndex index, ConfigInputFormat config) {
        return new IndexMetadataImpl(index, config);
    }

    /** Is this one of the special fields that only occur in the index metadata document? */
    public static boolean isMetadataDocField(String luceneFieldName) {
        return luceneFieldName.startsWith(MetadataDocument.INDEX_METADATA_FIELD_PREFIX);
    }

    public Query metadataDocQuery() {
        return metadataDocument.query();
    }

    /**
     * Manages the index metadata document.
     *
     * We store the metadata in a special document. This class takes care of that.
     */
    private static class MetadataDocument {

        /** How to recognize field related to index metadata */
        private static final String INDEX_METADATA_FIELD_PREFIX = "__index_metadata";

        /** Name in our index for the JAXB metadata field */
        private static final String METADATA_FIELD_NAME = INDEX_METADATA_FIELD_PREFIX + "__";

        /** Index metadata document gets a marker field so we can find it again (value same as field name) */
        private static final String METADATA_MARKER = INDEX_METADATA_FIELD_PREFIX + "_marker__";

        /** Query to find the metadata document in the index */
        private static final TermQuery METADATA_DOC_QUERY = new TermQuery(new Term(METADATA_MARKER, METADATA_MARKER));

        public static String getMetadataJson(IndexReader reader, int docId) throws IOException {
            return reader.storedFields().document(docId).get(METADATA_FIELD_NAME);
        }

        public static Integer getMetadataDocId(IndexReader reader) throws IOException {
            IndexSearcher searcher = new IndexSearcher(reader);
            final List<Integer> docIds = new ArrayList<>();
            searcher.search(METADATA_DOC_QUERY, new LuceneUtil.SimpleDocIdCollector(docIds));
            if (docIds.isEmpty())
                return null;
            if (docIds.size() > 1)
                throw new InvalidIndex("Multiple index metadata found!");
            return docIds.get(0);
        }

        private int metadataDocId = -1;

        public Query query() {
            return METADATA_DOC_QUERY;
        }

        public void saveToIndex(BlackLabIndexWriter indexWriter, IndexMetadataImpl metadata) {
            try {
                // Serialize metadata to JSON
                String metadataJson = serializeToJson(metadata);

                // Write debug files
                File tmpDir = new File(System.getProperty("java.io.tmpdir"));
                File debugJackson = new File(tmpDir, "debug-metadata.json");
                FileUtils.writeStringToFile(debugJackson, metadataJson, StandardCharsets.UTF_8);

                updateMetadataDoc(indexWriter, metadataJson);
            } catch (IOException e) {
                throw new InvalidIndex("Error saving index metadata", e);
            }
        }

        public void saveToIndex(BlackLabIndexWriter indexWriter, String metadataJson) {
            try {
                updateMetadataDoc(indexWriter, metadataJson);
            } catch (IOException e) {
                throw new InvalidIndex("Error saving index metadata", e);
            }
        }

        private void updateMetadataDoc(BlackLabIndexWriter indexWriter, String metadataJson) throws IOException {
            // Create a metadata document with the metadata JSON, config format file,
            // and a marker field to we can find it again
            BLInputDocument indexmetadataDoc = new BLInputDocument(BLInputDocument.DocType.INDEXMETADATA);
            indexmetadataDoc.addStoredField(METADATA_FIELD_NAME, metadataJson);
            indexmetadataDoc.addField(METADATA_MARKER, METADATA_MARKER,
                    BLFieldType.INDEX_METADATA_MARKER_FIELD_TYPE);
            TermQuery query = new TermQuery(METADATA_DOC_QUERY.getTerm());
            indexWriter.writer().updateDocuments(query, List.of(indexmetadataDoc), true);
        }

        private String serializeToJson(IndexMetadataImpl metadata) {
            try {
                return Json.getJaxbWriter().writeValueAsString(metadata);
            } catch (IOException e) {
                throw new InvalidIndex(e);
            }
        }

        public int getDocumentId() {
            return metadataDocId;
        }
    }

    private void fixAfterDeserialization(BlackLabIndex index, int metadataDocId) {
        metadataDocument.metadataDocId = metadataDocId;

        this.index = index;

        indexWriter = index.indexMode() ? (BlackLabIndexWriter)index : null;
        tokenCount = 0;
        documentCount = 0;
        synchronized (this) {
            tokenCountCalculated = false;
        }
        // (already set) metadataDocument = new MetadataDocument();

        annotatedFields.fixAfterDeserialization(index, this);
        MetadataFieldValues.Factory factory = createMetadataFieldValuesFactory();
        metadataFields.fixAfterDeserialization(index, this, factory);
        if (!index.indexMode())
            freeze();
    }

    /** Our index */
    @XmlTransient
    protected BlackLabIndex index;

    /** Corpus-level custom properties */
    private final CustomPropsMap custom = new CustomPropsMap();

    @XmlAccessorType(XmlAccessType.FIELD)
    static class VersionInfo {
        /** When BlackLab.jar was built */
        public String blackLabBuildTime;

        /** BlackLab version used to (initially) create index */
        public String blackLabVersion;

        /** Scm revision (i.e. Git hash) used to (initially) create index */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public String blackLabScmRevision;

        /** Format the index uses */
        public String indexFormat;

        /** Time at which index was created */
        public String timeCreated;

        /** Time at which index was created */
        public String timeModified;

        public void populateWithDefaults() {
            blackLabBuildTime = BlackLab.buildTime();
            blackLabVersion = BlackLab.version();
            blackLabScmRevision = BlackLab.getBuildScmRevision();
            timeCreated =  TimeUtil.timestamp();
            timeModified =  TimeUtil.timestamp();
            indexFormat =  LATEST_INDEX_FORMAT;
        }
    }

    private final VersionInfo versionInfo = new VersionInfo();

    /** May all users freely retrieve the full content of documents, or is that restricted? */
    private boolean contentViewable = false;

    /**
     * Indication of the document format(s) in this index.
     *
     * This is in the form of a format identifier as understood by the
     * DocumentFormats class (either an abbreviation or a (qualified) class name).
     */
    private String documentFormat;

    @XmlTransient
    protected long tokenCount = 0;

    @XmlTransient
    protected Map<String, CorpusSize.Count> countPerField = new LinkedHashMap<>();

    /** Have we determined our tokenCount from the index? (done lazily) */
    @XmlTransient
    private boolean tokenCountCalculated;

    /** Our metadata fields */
    protected MetadataFieldsImpl metadataFields = null;

    /** Our annotated fields */
    protected AnnotatedFieldsImpl annotatedFields;

    /** How many documents are in our index? */
    @XmlTransient
    private int documentCount;

    /** How many annotated field values are in our index? (will count documents multiple times if there's multiple
        annotated fields) */
    @XmlTransient
    private int documentVersionCount;

    /** Contents of the documentFormat config file at index creation time. */
    @SuppressWarnings("unused")
    @JsonProperty("documentFormatConfig")
    private String documentFormatConfigFileContents = "(not set)";

    @XmlTransient
    private BlackLabIndexWriter indexWriter;

    @XmlTransient
    private final MetadataDocument metadataDocument = new MetadataDocument();

    /** Is this instance frozen, that is, are all mutations disallowed? */
    @XmlTransient
    private final FreezeStatus frozen = new FreezeStatus();

    /** Free-form flags that indicate how indexing was done.
     *
     * This can be used to deal with slight differences in index format,
     * e.g. whether inline tags are indexed once or twice (once with, once
     * without attributes) without having to change the index format version.
     *
     * Use sparingly, and flags should generally be temporary, to be removed
     * when it is no longer needed.
     */
    private final Map<String, String> indexFlags = new HashMap<>();

    // For JAXB deserialization
    @SuppressWarnings("unused")
    IndexMetadataImpl() {}

    /**
     * Create index metadata object for a new index.
     *
     * Either based on config if supplied, or populated with default values.
     */
    private IndexMetadataImpl(BlackLabIndex index, ConfigInputFormat config) {
        this.index = index;
        metadataFields = new MetadataFieldsImpl(index, createMetadataFieldValuesFactory());
        metadataFields.setTopLevelCustom(custom); // for special fields, metadata groups
        annotatedFields = new AnnotatedFieldsImpl(index);
        annotatedFields.setTopLevelCustom(custom); // for annotation groups

        this.indexWriter = index.indexMode() ? (BlackLabIndexWriter)index : null;

        // Create new index metadata from config
        File dir = index.indexDirectory();
        if (config == null)
            populateWithDefaults(index);
        else
            populateFromConfig(config, dir);

        // Indicate that we're indexing relations twice now, once with and once without attributes
        setIndexFlag(IFL_INDEX_RELATIONS_TWICE, Boolean.TRUE.toString());

        documentFormatConfigFileContents = config == null ? "(no config)" : config.getOriginalFileContents();
        if (index.indexMode())
            save(); // save debug file if any

        // During indexing, return a default field config if you try to get a missing field,
        // so not all metadata fields have to be declared in advance (useful with forEach).
        metadataFields.setThrowOnMissingField(!index.indexMode());
    }

    private void populateFromConfig(ConfigInputFormat config, File indexDirectory) {
        ensureNotFrozen();
        ConfigCorpus corpusConfig = config.getCorpusConfig();
        String displayName = corpusConfig.getDisplayName();
        if (StringUtils.isEmpty(displayName))
            displayName = IndexMetadata.indexNameFromDirectory(indexDirectory);
        custom.put(KEY_CUSTOM_DISPLAY_NAME, displayName);
        custom.put(KEY_CUSTOM_DESCRIPTION, corpusConfig.getDescription());
        custom.put(KEY_CUSTOM_TEXT_DIRECTION, corpusConfig.getTextDirection().getCode());
        for (Map.Entry<String, String> e: corpusConfig.getSpecialFields().entrySet()) {
            if (!e.getKey().equals(MetadataFields.SPECIAL_FIELD_SETTING_PID))
                custom.put(e.getKey(), e.getValue());
        }
        custom.put(KEY_CUSTOM_UNKNOWN_CONDITION, config.getMetadataDefaultUnknownCondition().stringValue());
        custom.put(KEY_CUSTOM_UNKNOWN_VALUE, config.getMetadataDefaultUnknownValue());
        // Also set on metadataFields so dynamically registered fields get the right defaults
        metadataFields.setDefaultUnknownCondition(config.getMetadataDefaultUnknownCondition().stringValue());
        metadataFields.setDefaultUnknownValue(config.getMetadataDefaultUnknownValue());

        addGroupsInfoFromConfig(config);

        contentViewable =  corpusConfig.isContentViewable();
        documentFormat = config.getName();
        versionInfo.populateWithDefaults();
        metadataFields.setDefaultAnalyzer(config.getMetadataDefaultAnalyzer());
        if (corpusConfig.getSpecialFields().containsKey(MetadataFields.SPECIAL_FIELD_SETTING_PID))
            metadataFields.setPidField(corpusConfig.getSpecialFields().get(MetadataFields.SPECIAL_FIELD_SETTING_PID));

        addFieldInfoFromConfig(config);
    }

    private void addFieldInfoFromConfig(ConfigInputFormat config) {
        // Add metadata info
        for (ConfigMetadataBlock b: config.getMetadata()) {
            handleMetadataBlock(b);
        }

        // Add annotated field info
        for (ConfigAnnotatedField f: config.getAnnotatedFields().values()) {
            annotatedFields.addFromConfig(f);
        }

        // Also (recursively) add metadata and annotated field config from any linked
        // documents
        for (ConfigLinkedDocument ld: config.getLinkedDocuments().values()) {
            InputFormatInfo inputFormat = DocumentFormats.getFormat(ld.getInputFormat()).orElseThrow(() ->
                    new DocumentFormatNotFound("Unknown input format " + ld.getInputFormat() + " for linked document " + ld.getName()));
            if (inputFormat.isConfigurationBased()) {
                addFieldInfoFromConfig(inputFormat.getConfig());
            }
        }

    }

    private void handleMetadataBlock(ConfigMetadataBlock b) {
        for (ConfigMetadataField f: b.getFields()) {
            if (f.isForEach())
                continue;
            MetadataFieldImpl metadataField = metadataFields.addFromConfig(f);
        }
        for (ConfigMetadataBlock nestedBlock: b.getBlocks()) {
            handleMetadataBlock(nestedBlock);
        }
    }

    private void addGroupsInfoFromConfig(ConfigInputFormat config) {
        // Metadata field groups
        ConfigCorpus corpusConfig = config.getCorpusConfig();
        Map<String, MetadataFieldGroupImpl> metaGroups = new LinkedHashMap<>();
        for (ConfigMetadataFieldGroup g: corpusConfig.getMetadataFieldGroups()) {
            MetadataFieldGroupImpl group = new MetadataFieldGroupImpl(g.getName(), g.getFields(),
                    g.isAddRemainingFields());
            metaGroups.put(group.name(), group);
        }
        metadataFields.setMetadataGroups(metaGroups);

        // Annotation groups
        custom.put(KEY_CUSTOM_ANNOTATION_GROUPS, new LinkedHashMap<>());
        for (Map.Entry<String, List<ConfigAnnotationGroup>> entry: corpusConfig.getAnnotationGroups().entrySet()) {
            String fieldName = entry.getKey();
            List<AnnotationGroup> annotGroups = new ArrayList<>();
            for (ConfigAnnotationGroup cfgAnnotGroup: entry.getValue()) {
                String groupName = cfgAnnotGroup.getName();
                List<String> annotations = cfgAnnotGroup.getAnnotations();
                boolean addRemaining = cfgAnnotGroup.isAddRemainingAnnotations();
                annotGroups.add(new AnnotationGroup(fieldName, groupName, annotations, addRemaining));
            }
            this.annotatedFields.putAnnotationGroups(fieldName, new AnnotationGroups(fieldName, annotGroups));
        }

        // NOTE: We don't process linkedDocuments here, as that would just override the main config's groups!
        // linkedDocuments is a legacy feature, superseded by using doc() from XPath.
    }

    private void populateWithDefaults(BlackLabIndex index) {
        ensureNotFrozen();
        File dir = index.indexDirectory();
        if (dir != null)
            custom.put(KEY_CUSTOM_DISPLAY_NAME, IndexMetadata.indexNameFromDirectory(dir));
        custom.put(KEY_CUSTOM_DESCRIPTION, "");
        custom.put(KEY_CUSTOM_TEXT_DIRECTION, "ltr");
        // Store default unknown condition/value (NEVER/unknown) in custom for consistency
        custom.put(KEY_CUSTOM_UNKNOWN_CONDITION, UnknownCondition.NEVER.stringValue());
        custom.put(KEY_CUSTOM_UNKNOWN_VALUE, "unknown");
        versionInfo.populateWithDefaults();
        metadataFields.clearSpecialFields();
        custom.put(KEY_CUSTOM_ANNOTATION_GROUPS, new LinkedHashMap<>());
        custom.put(KEY_CUSTOM_METADATA_FIELD_GROUPS, new LinkedHashMap<>());
    }

    @Override
    public void setIndexFlag(String name, String value) {
        indexFlags.put(name, value);
    }

    @Override
    public String indexFlag(String name) {
        return indexFlags.getOrDefault(name, "");
    }

    @Override
    public AnnotatedFieldsImpl annotatedFields() {
        return annotatedFields;
    }

    @Override
    public MetadataFieldsImpl metadataFields() {
        return metadataFields;
    }

    /**
     * Is the content freely viewable by all users, or is it restricted?
     *
     * @return true if the full content may be retrieved by anyone
     */
    @Override
    public boolean contentViewable() {
        return contentViewable;
    }

    /**
     * What format(s) is/are the documents in?
     *
     * This is in the form of a format identifier as understood by the
     * DocumentFormats class (either an abbreviation or a (qualified) class name).
     *
     * @return the document format(s)
     */
    @Override
    public String documentFormat() {
        return documentFormat;
    }

    @Override
    public String documentFormatConfigFileContents() {
        return documentFormatConfigFileContents;
    }

    /**
     * What version of the index format is this?
     *
     * @return the index format version
     */
    @Override
    public String indexFormat() {
        return versionInfo.indexFormat;
    }

    /**
     * When was this index created?
     *
     * @return date/time stamp
     */
    @Override
    public String timeCreated() {
        return versionInfo.timeCreated;
    }

    /**
     * When was this index last modified?
     *
     * @return date/time stamp
     */
    @Override
    public String timeModified() {
        return versionInfo.timeModified;
    }

    /**
     * When was the BlackLab.jar used for indexing built?
     *
     * @return date/time stamp
     */
    @Override
    public String indexBlackLabBuildTime() {
        return versionInfo.blackLabBuildTime;
    }

    /**
     * When was the BlackLab.jar used for indexing built?
     *
     * @return date/time stamp
     */
    @Override
    public String indexBlackLabVersion() {
        return versionInfo.blackLabVersion;
    }

    /**
     * What was the SCM version (i.e. Git hash) for the BlackLab.jar used for indexing?
     * @return the SCM version
     */
    @Override
    public String indexBlackLabScmRevision() {
        String rev = versionInfo.blackLabScmRevision;
        return StringUtils.isEmpty(rev) ? "UNKNOWN" : rev;
    }

    // Methods that mutate data
    // ------------------------------------

    synchronized AnnotatedFieldImpl getOrCreateAnnotatedField(String name) {
        ensureNotFrozen();
        AnnotatedFieldImpl cfd = null;
        if (annotatedFields.exists(name))
            cfd = ((AnnotatedFieldImpl) annotatedField(name));
        if (cfd == null) {
            cfd = new AnnotatedFieldImpl(index, name);
            annotatedFields.put(name, cfd);
        }
        return cfd;
    }

    /**
     * Indicate that the index was modified, so that fact will be recorded in the
     * metadata file.
     */
    @Override
    public void updateLastModified() {
        ensureNotFrozen();
        versionInfo.timeModified = TimeUtil.timestamp();
    }

    /**
     * While indexing, check if an annotated field is already registered in the
     * metadata, and if not, add it now.
     *
     * @param fieldWriter field to register
     * @return registered annotated field
     */
    @Override
    public synchronized AnnotatedField registerAnnotatedField(AnnotatedFieldWriter fieldWriter) {
        String fieldName = fieldWriter.name();
        AnnotatedFieldImpl cf = annotatedFields.get(fieldName);
        int metadataDocs = metadataDocument.getDocumentId() >= 0 ? 1 : 0;
        if (indexWriter.writer().getNumberOfDocs() > metadataDocs) {
            for (AnnotationWriter writer: fieldWriter.annotationWriters()) {
                Annotation existing = cf == null ? null : cf.annotations().get(writer.name());
                if (writer.hasForwardIndex() != (existing != null && existing.hasForwardIndex()) ||
                        (writer.hasForwardIndex() && writer.mainSensitivity() !=
                                (existing.hasSensitivity(MatchSensitivity.SENSITIVE) ?
                                        MatchSensitivity.SENSITIVE : MatchSensitivity.INSENSITIVE))) {
                    throw new InvalidInputFormatConfig("Cannot change the forward index for annotation '" +
                            fieldName + "%" + writer.name() + "' in a non-empty corpus; reindex the corpus.");
                }
            }
            if (cf != null) {
                for (Annotation existing: cf.annotations()) {
                    if (existing.hasForwardIndex() && !fieldWriter.hasAnnotation(existing.name())) {
                        throw new InvalidInputFormatConfig("Missing forward-indexed annotation '" +
                                fieldName + "%" + existing.name() + "' in a non-empty corpus; reindex the corpus.");
                    }
                }
            }
        }
        if (cf == null) {
            ensureNotFrozen();

            // Not registered yet; do so now. Note that we only add the main annotation,
            // not the other annotations, but that's okay; they're not needed at index
            // time and will be detected at search time.
            cf = getOrCreateAnnotatedField(fieldName);
        }

        // Make sure all the annotations, their sensitivities, the offset sensitivity, whether
        // they have a forward index, and the main annotation are all registered correctly.
        for (AnnotationWriter annotationWriter: fieldWriter.annotationWriters()) {
            AnnotationImpl annotation = cf.getOrCreateAnnotation(annotationWriter.name());
            for (MatchSensitivity matchSensitivity: annotationWriter.sensitivitySuffixes()) {
                annotation.addSensitivity(matchSensitivity);
            }
            if (annotationWriter.includeOffsets())
                annotation.setOffsetsMatchSensitivity(annotationWriter.mainSensitivity());
            annotation.setForwardIndex(annotationWriter.hasForwardIndex());
            annotation.createSensitivities(annotationWriter.getSensitivitySetting());
            //annotation.setOffsetsSensitivity(annotation.mainSensitivity().sensitivity());
            annotationWriter.setAnnotation(annotation);
        }
        String mainAnnotName = fieldWriter.mainAnnotation().name();
        cf.getOrCreateAnnotation(mainAnnotName); // create main annotation
        cf.setMainAnnotationName(mainAnnotName); // set main annotation
        cf.setDefaultSearchAnnotation(fieldWriter.defaultSearchAnnotation());
        fieldWriter.setAnnotatedField(cf);

        return cf;
    }

    /**
     * Set the display name for this index. Only makes sense in index mode where the
     * change will be saved. Usually called when creating an index.
     *
     * @param displayName the display name to set.
     */
    @Override
    public void setDisplayName(String displayName) {
        ensureNotFrozen();
        if (displayName.length() > 80)
            displayName = StringUtils.abbreviate(displayName, 75);
        custom.put(KEY_CUSTOM_DISPLAY_NAME, displayName);
    }

    public void setDescription(String description) {
        ensureNotFrozen();
        custom.put(KEY_CUSTOM_DESCRIPTION, description);
    }

    /**
     * Set a document format (or formats) for this index.
     *
     * This should be a format identifier as understood by the DocumentFormats class
     * (either an abbreviation or a (qualified) class name).
     *
     * It only makes sense to call this in index mode, where this change will be
     * saved.
     *
     * @param documentFormat the document format to store
     */
    @Override
    public void setDocumentFormat(String documentFormat) {
        ensureNotFrozen();
        this.documentFormat = documentFormat;
    }

    /**
     * Used when creating an index to initialize contentViewable setting. Do not use
     * otherwise.
     *
     * It is also used to support a deprecated configuration setting in BlackLab
     * Server, but this use will eventually be removed.
     *
     * @param contentViewable whether content may be freely viewed
     */
    @Override
    public void setContentViewable(boolean contentViewable) {
        ensureNotFrozen();
        this.contentViewable = contentViewable;
    }

    @Override
    public boolean freeze() {
        boolean b = frozen.freeze();
        if (b) {
            annotatedFields.freeze();
            metadataFields.freeze();
        }
        return b;
    }

    @Override
    public boolean isFrozen() {
        return frozen.isFrozen();
    }

    protected void ensureMainAnnotatedFieldSet() {
        if (annotatedFields.main() != null)
            return; // we already know our main annotated field, probably from the metadata

        // "Detect" main contents field and main annotations of annotated fields
        AnnotatedFieldImpl mainAnnotatedField = null;
        for (AnnotatedField d: annotatedFields()) {
            if (mainAnnotatedField == null)
                mainAnnotatedField = (AnnotatedFieldImpl) d;
        }
        if (mainAnnotatedField != null)
            annotatedFields.setMainAnnotatedField(mainAnnotatedField);
    }

    @Override
    public synchronized long tokenCount() {
        ensureDocsAndTokensCounted();
        return tokenCount;
    }

    @Override
    public synchronized Map<String, CorpusSize.Count> countPerField() {
        ensureDocsAndTokensCounted();
        return Collections.unmodifiableMap(countPerField);
    }

    @Override
    public synchronized int documentCount() {
        ensureDocsAndTokensCounted();
        return documentCount;
    }

    @Override
    public synchronized int documentVersionCount() {
        ensureDocsAndTokensCounted();
        return documentVersionCount;
    }

    private synchronized void ensureDocsAndTokensCounted() {
        if (!tokenCountCalculated) {
            tokenCountCalculated = true;
            tokenCount = 0;
            countPerField.clear();
            if (!isNewIndex()) {
                // Count tokens for each field (and documents while we're at it)
                documentVersionCount = 0;
                documentCount = 0;
                for (AnnotatedField field: annotatedFields()) {
                    CorpusSize.Count fieldCount = new CorpusSize.Count(0, 0); // [0] = token count, [1] = document count
                    if (field.mainAnnotation() != null) // can happen if we e.g. store linked metadata XML
                        countPerField.put(field.name(), fieldCount);
                }
                index.forEachDocument(segment -> segmentDocId -> {
                    boolean firstField = true;
                    for (AnnotatedField field: annotatedFields()) {
                        Annotation annot = field.mainAnnotation();
                        if (annot == null) // can happen if we e.g. store linked metadata XML
                            continue;
                        CorpusSize.Count fieldCount = countPerField.get(field.name());
                        // Add up token counts for all the documents
                        String luceneField = annot.mainSensitivity().luceneField();
                        AnnotationForwardIndex fi = FieldForwardIndex.get(segment, luceneField);
                        int docLength = (int) fi.docLength(segmentDocId);
                        if (docLength > 0) {
                            // Positive docLength means that this document has a value for this annotated field
                            // (e.g. the index metadata document does not and returns 0)
                            fieldCount.add(1,
                                    (long) docLength);
                            documentVersionCount++;
                            if (firstField) {
                                documentCount++;
                            }
                        }
                        firstField = false;
                    }
                });
                tokenCount = countPerField.values().stream().mapToLong(CorpusSize.Count::getTokens).sum();
            }
        }
    }

    @Override
    public void save() {
        if (!index.indexMode())
            throw new UnsupportedOperationException("Cannot save indexmetadata in search mode!");
        if (indexWriter == null)
            throw new IllegalStateException("Cannot save indexmetadata, indexWriter == null");

        if (!isFrozen())
            ensureMainAnnotatedFieldSet();

        metadataDocument.saveToIndex(indexWriter, this);
    }

    @Override
    public void addToTokenCount(long tokensProcessed) {
        // We don't keep the token count in the metadata in the integrated
        // index format because it cannot change during indexing.
        // However, we do want to keep track of it while creating or appending.
        // We just don't check that the metadata isn't frozen (we don't care what value gets written there)
        tokenCount += tokensProcessed;
    }

    /**
     * Is this a new, empty index?
     *
     * An empty index is one that doesn't have a main contents field yet.
     *
     * @return true if it is, false if not.
     */
    @Override
    public boolean isNewIndex() {
        // An empty index only contains the index metadata document
        return index.reader().numDocs() <= 1;
    }

    protected MetadataFieldValues.Factory createMetadataFieldValuesFactory() {
        return new MetadataFieldValuesFromIndex.Factory(index);
    }

    @Override
    public int metadataDocId() {
        return metadataDocument.getDocumentId();
    }

    @Override
    public CustomPropsMap custom() {
        return custom;
    }

    @Override
    public String getIndexMetadataAsString() {
        try {
            return MetadataDocument.getMetadataJson(index.reader(), metadataDocId());
        } catch (IOException e) {
            throw BlackLabException.wrapRuntime(e);
        }
    }

    @Override
    public void setIndexMetadataFromString(String metadata) {
        if (!index.indexMode())
            throw new UnsupportedOperationException("Cannot save indexmetadata in search mode!");
        metadataDocument.saveToIndex(indexWriter, metadata);
    }

    @Override
    public BlackLabIndex.IndexType getIndexType() {
        return BlackLabIndex.IndexType.INTEGRATED;
    }
}
