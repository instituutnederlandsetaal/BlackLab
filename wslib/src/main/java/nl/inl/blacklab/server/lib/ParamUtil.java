package nl.inl.blacklab.server.lib;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.lang3.StringUtils;
import org.apache.lucene.search.Query;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import nl.inl.blacklab.exceptions.InvalidQuery;
import nl.inl.blacklab.queryParser.corpusql.BcqlQueryLanguageParser;
import nl.inl.blacklab.resultproperty.DocGroupProperty;
import nl.inl.blacklab.resultproperty.DocGroupPropertySize;
import nl.inl.blacklab.resultproperty.DocProperty;
import nl.inl.blacklab.resultproperty.HitGroupProperty;
import nl.inl.blacklab.resultproperty.HitProperty;
import nl.inl.blacklab.resultproperty.HitPropertyHitText;
import nl.inl.blacklab.search.BlackLabIndex;
import nl.inl.blacklab.search.ConcordanceType;
import nl.inl.blacklab.search.SingleDocIdFilter;
import nl.inl.blacklab.search.extensions.XFRelations;
import nl.inl.blacklab.search.indexmetadata.AnnotatedField;
import nl.inl.blacklab.search.indexmetadata.AnnotatedFieldNameUtil;
import nl.inl.blacklab.search.indexmetadata.MatchSensitivity;
import nl.inl.blacklab.search.indexmetadata.MetadataField;
import nl.inl.blacklab.search.indexmetadata.MetadataFields;
import nl.inl.blacklab.search.results.SampleParameters;
import nl.inl.blacklab.search.results.SearchSettings;
import nl.inl.blacklab.search.results.hitresults.ContextSize;
import nl.inl.blacklab.search.results.hitresults.HitGroupCollocationScorer;
import nl.inl.blacklab.search.results.hitresults.HitGroupScorer;
import nl.inl.blacklab.search.textpattern.TextPattern;
import nl.inl.blacklab.search.textpattern.TextPatternPositionFilter;
import nl.inl.blacklab.server.config.BLSConfig;
import nl.inl.blacklab.server.exceptions.BadRequest;
import nl.inl.blacklab.server.exceptions.BlsException;
import nl.inl.blacklab.server.exceptions.NotFound;
import nl.inl.blacklab.server.jobs.ContextSettings;
import nl.inl.blacklab.server.jobs.WindowSettings;
import nl.inl.blacklab.server.lib.results.ApiVersion;
import nl.inl.blacklab.server.lib.results.WebserviceOperations;
import nl.inl.blacklab.server.util.BlsUtils;
import nl.inl.blacklab.server.util.GapFiller;
import nl.inl.blacklab.webservice.WebserviceOperation;
import nl.inl.blacklab.webservice.WsParam;
import nl.inl.util.Json;

/**
 * Utility methods for webservice requests interpreting query parameters.
 * <p>
 * Offers e.g. methods that instantiate Search objects.
 */
public class ParamUtil {

    /** utility class */
    private ParamUtil() {}

    /** Explicitly requested sensitivity, or null if neither parameter was supplied. */
    public static MatchSensitivity sensitivity(QueryParams qpar) {
        Optional<String> value = qpar.opt(WsParam.SENSITIVITY);
        if (value.isPresent()) {
            String val = value.get();
            if (val.equalsIgnoreCase("true") || val.equalsIgnoreCase("false")) {
                // support these values as well, for backwards compatibility with the old "sensitive" parameter
                return val.equalsIgnoreCase("true") ? MatchSensitivity.SENSITIVE : MatchSensitivity.INSENSITIVE;
            }
            try {
                return MatchSensitivity.fromName(val);
            } catch (IllegalArgumentException e) {
                throw new BadRequest("INVALID_SENSITIVITY", "Unknown sensitivity: " + val);
            }
        }
        return qpar.optBool(WsParam.SENSITIVE)
                .map(sensitive -> sensitive ? MatchSensitivity.SENSITIVE : MatchSensitivity.INSENSITIVE)
                .orElse(null);
    }

    /** Resolve the index a request wants to access */
    public static BlackLabIndex index(String corpusName) {
        return QueryParams.DEFAULT_INDEX_RESOLVER.resolve(corpusName);
    }

    /**
     * The pattern as passed by the user.
     *
     * This excludes the (optionally added) within clause for context.
     *
     * E.g. if the user has passed context=s, we add within &lt;s/&gt; to the
     * query so we can capture the relevant sentence span for the requested
     * context. This is a separate method because we don't want to report
     * this query with the additional clause in the response.
     *
     * Optionally fill in gaps in the patt parameter using the pattGapData provided.
     *
     * @param index index we're searching
     * @param pattLang pattern language (usually corpusql)
     * @param pattern pattern string
     * @param pattGapData optional pattern gap data if the pattern string contains gaps
     * @return original query without the optionally added within clause
     * @throws BlsException
     */
    public static Optional<TextPattern> patternNoWithinContextTag(BlackLabIndex index, String pattLang,
            String pattern, String pattGapData) throws BlsException {
        TextPattern textPattern = null;
        if (!StringUtils.isBlank(pattern)) {
            if (pattLang.matches("default|corpusql") && !StringUtils.isBlank(pattGapData) && GapFiller.hasGaps(pattern)) {
                // CQL query with gaps, and TSV data to put in the gaps
                try {
                    textPattern = GapFiller.parseBcqlGapQuery(index, pattern, pattGapData);
                } catch (InvalidQuery e) {
                    throw new BadRequest("PATT_SYNTAX_ERROR",
                            "Syntax error in gapped CorpusQL pattern: " + e.getMessage());
                }
            } else {
                textPattern = BlsUtils.parsePatt(index, pattern, pattLang);
            }
        }
        return Optional.ofNullable(textPattern);
    }

    /**
     * The pattern to find in the corpus.
     *
     * This includes the (optionally added) within clause for context.
     * E.g. if the user has passed context=s, we add within &lt;s/&gt; to the
     * query so we can capture the relevant sentence span for the requested
     * context. This is a separate method because we don't want to report
     * this query with the additional clause in the response.
     *
     * @param index index we're searching
     * @param pattLang pattern language (usually corpusql)
     * @param pattern pattern string
     * @param pattGapData optional pattern gap data if the pattern string contains gaps
     * @return query with optionally added within clause
     * @throws BlsException
     */
    public static Optional<TextPattern> pattern(BlackLabIndex index, String pattLang,
            String pattern, String pattGapData, String withinTag) throws BlsException {
        Optional<TextPattern> textPattern = patternNoWithinContextTag(index, pattLang, pattern, pattGapData);
        if (textPattern.isEmpty())
            return Optional.empty();
        TextPattern patternWithin = textPattern.get();
        if (withinTag != null) {
            patternWithin = ensureWithinTag(patternWithin, withinTag, XFRelations.DEFAULT_CONTEXT_REL_NAME);
        }
        return patternWithin == null ? Optional.empty() : Optional.of(patternWithin);
    }

    private static TextPattern ensureWithinTag(TextPattern pattern, String tagName, String captureRelsAs) {
        boolean withinTag = pattern instanceof TextPatternPositionFilter &&
                ((TextPatternPositionFilter) pattern).isWithinTag(tagName);
        if (!withinTag) {
            // add "within rcapture(<TAGNAME/>)" to the pattern, so we can produce the requested context later
            // NOTE: actually, we use a special operation so this works even if the match spans multiple sentences
            //       (for the example of context=s)
            return TextPattern.createRelationCapturingWithinQuery(pattern, tagName, captureRelsAs);
        }
        return pattern;
    }

    public static ContextSize getContext(QueryParams params) {
        String contextParam = params.get(WsParam.CONTEXT); // context or wordsaroundhit (deprecated)
        if (StringUtils.isEmpty(contextParam))
            contextParam = params.get(WsParam.WORDS_AROUND_HIT);
        return getContext(contextParam, params.config());
    }

    public static ContextSize getContext(String contextParam, BLSConfig config) {
        int maxContextSize = config.getParameters().getContextSize().getMaxInt();
        int maxSnippetLength = ContextSize.maxSnippetLengthFromMaxContextSize(maxContextSize);
        return ContextSize.fromContextDef(contextParam, maxSnippetLength);
    }

    public static boolean getIncludeGroupContents(Boolean includeGroupContents, BLSConfig config) {
        boolean defVal = config.getParameters().isWriteHitsAndDocsInGroupedHits();
        return includeGroupContents == null ? defVal : includeGroupContents;
    }

    /**
     * Returns a list of metadata fields to write out.
     * <p>
     * By default, all metadata fields are returned.
     * Special fields (pidField, titleField, etc...) are always returned.
     *
     * @return a list of metadata fields to write out, as specified by the "listmetadatavalues" query parameter.
     */
    public static List<MetadataField> getMetadataToInclude(BlackLabIndex index, List<String> requestedFields) {
        boolean includeAllFields = requestedFields.isEmpty() || requestedFields.contains("*");
        if (includeAllFields)
            return index.metadataFields().toList();
        List<MetadataField> ret = new ArrayList<>();
        MetadataFields fields = index.metadataFields();
        for (String field: requestedFields) {
            ret.add(fields.get(field));
        }
        return ret;
    }

    public static WindowSettings windowSettings(QueryParams qpar, boolean isCsv) {
        return windowSettings(qpar.getLong(WsParam.FIRST_RESULT), qpar.getLong(WsParam.NUMBER_OF_RESULTS), qpar.config(), isCsv);
    }

    public static WindowSettings windowSettings(long firstResultToShow, long numberOfResultsToShow, BLSConfig config, boolean isCsv) {
        long maxSize = WebserviceOperations.getMaxWindowSize(config, isCsv);
        if (numberOfResultsToShow < 0)
            numberOfResultsToShow = isCsv ? maxSize : WsParam.NUMBER_OF_RESULTS.getDefaultLong();
        long size = Math.min(numberOfResultsToShow, maxSize);
        if (firstResultToShow < 0)
            firstResultToShow = 0;
        return new WindowSettings(firstResultToShow, size);
    }

    public static DocProperty docGroupProperty(BlackLabIndex index, String groupBy) throws BlsException {
        DocProperty groupProp;
        if (groupBy == null)
            return null;
        groupProp = DocProperty.deserialize(index, groupBy);
        if (groupProp == null)
            throw new BadRequest("UNKNOWN_GROUP_PROPERTY", "Unknown group property '" + groupBy + "'.");
        return groupProp;
    }

    public static DocGroupProperty docGroupSortProperty(String groupBy, String sortBy, String viewGroup) {
        DocGroupProperty sortProp = null;
        if (groupBy != null) {
            if (sortBy != null && viewGroup == null) {
                // Sorting refers to results within the group when viewing contents of a group
                sortProp = DocGroupProperty.deserialize(sortBy);
            }
        }
        if (sortProp == null) {
            // By default, show largest group first
            sortProp = new DocGroupPropertySize();
        }
        return sortProp;
    }

    public static DocProperty docSortProperty(BlackLabIndex index, String groupBy, String sortBy, String viewGroup) {
        if (groupBy != null && viewGroup == null) {
            // looking at groups; don't bother sorting the underlying
            // results themselves (sorting is explicitly ignored anyway in ResultsGrouper::init)
            return null;
        }
        return sortBy == null ? null : DocProperty.deserialize(index, sortBy);
    }

    public static HitGroupProperty hitGroupSortProperty(WebserviceOperation operation, boolean hasGroupBy, String sortBy, String viewGroup, HitGroupProperty defaultSortBy) {
        if (operation.isDocsOperation())
            return defaultSortBy;
        HitGroupProperty sortProp = null;
        if (hasGroupBy) {
            if (sortBy != null && viewGroup == null) { // Sorting refers to results within the group when viewing contents of a group
                sortProp = HitGroupProperty.deserialize(sortBy);
            }
        }
        if (sortProp == null) {
            // By default, show largest group first
            sortProp = defaultSortBy;
        }
        return sortProp;
    }

    public static HitProperty hitsSortProperty(WebserviceOperation operation, AnnotatedField field, boolean hasGroupBy, String viewGroup, String sortBy, ContextSize contextSize) {
        if (operation.isDocsOperation())
            return null;
        if (hasGroupBy && viewGroup == null) {
            // looking at groups, or results within a group, don't bother sorting the underlying results
            // themselves (sorting is explicitly ignored anyway in ResultsGrouper::init)
            return null;
        }
        return sortBy == null ? null : HitProperty.deserialize(field, sortBy, contextSize);
    }

    public static SampleParameters sampleParams(Double sampleFraction, Long sampleNum, Long sampleSeed) {
        if (sampleFraction == null && sampleNum == null)
            return null;
        boolean withSeed = sampleSeed != null;
        SampleParameters p;
        if (sampleFraction != null) {
            double fraction = Math.max(Math.min(sampleFraction, 100), 0) / 100.0;
            if (withSeed)
                p = SampleParameters.percentage(fraction, sampleSeed);
            else
                p = SampleParameters.percentage(fraction);
        } else {
            if (withSeed) {
                p = SampleParameters.fixedNumber(sampleNum, sampleSeed);
            } else
                p = SampleParameters.fixedNumber(sampleNum);
        }
        return p;
    }

    public static SearchSettings searchSettings(long maxRetrieve, long maxCount, int fiMatchFactor, BLSConfig config) {
        long maxHitsToProcessAllowed = config.getParameters().getProcessHits().getMax();
        if (maxHitsToProcessAllowed >= 0
                && maxRetrieve > maxHitsToProcessAllowed) {
            maxRetrieve = maxHitsToProcessAllowed;
        }
        long maxHitsToCountAllowed = config.getParameters().getCountHits().getMax();
        if (maxHitsToCountAllowed >= 0
                && maxCount > maxHitsToCountAllowed) {
            maxCount = maxHitsToCountAllowed;
        }
        return SearchSettings.get(maxRetrieve, maxCount, fiMatchFactor);
    }

    public static ContextSettings contextSettings(ContextSize context, ConcordanceType concType, BLSConfig config) {
        context = context.clampedTo(
                config.getParameters().getContextSize().getMaxInt());
        return new ContextSettings(context, concType);
    }

    public static boolean useCache(boolean useCache, boolean debugMode) {
        return !debugMode || useCache;
    }



    // -------- Create Search instances -----------

    /**
     * Get the annotated field we want to search.
     *
     * Uses the main field if none was specified or the specified field doesn't exist,
     * so we can always return a valid field.
     *
     * Uses the optional "searchfield" parameter if present, or the
     * "field" parameter otherwise. This is only relevant for document contents (snippets)
     * requests on parallel corpora, where you may ask for a snippet from a different annotated
     * field than was searched.
     *
     * @param index corpus we're searching
     * @param fieldName field to find
     * @param overrideFieldName if set, try to find this field first; only use fieldName if not found
     * @return the annotated field
     */
    public static AnnotatedField getSearchField(BlackLabIndex index, String fieldName, String overrideFieldName) {
        AnnotatedField annotatedField = null;
        if (overrideFieldName != null)
            annotatedField = resolveFieldName(index, overrideFieldName).orElse(null);
        if (annotatedField == null) {
            Optional<AnnotatedField> field = resolveFieldName(index, fieldName);
            annotatedField = field.orElseGet(index::mainAnnotatedField);
        }
        return annotatedField;
    }

    /**
     * Get the annotated field for this operation.
     *
     * Uses the main field if none was specified or the specified field doesn't exist,
     * so we can always return a valid field.
     *
     * (see also {@link #getSearchField(BlackLabIndex, String, String)}, which also looks at the optional "searchfield"
     *  parameter in addition to the "field" parameter this method looks at)
     *
     * @return the annotated field
     */
    public static AnnotatedField getAnnotatedField(BlackLabIndex index, String fieldName) {
        return getSearchField(index, fieldName, null);
    }

    /** Find annotated field by the specified name or version name (parallel).
     *
     * @param fieldName the field name (or field version in a parallel corpus)
     */
    private static Optional<AnnotatedField> resolveFieldName(BlackLabIndex index, String fieldName) {
        AnnotatedField field = index.annotatedField(fieldName);
        if (field == null) {
            // See if field is actually a different version in a parallel corpus of the main field, e.g. "nl" if the
            // field is "contents__nl"
            String fieldVersion = AnnotatedFieldNameUtil.changeParallelFieldVersion(index.mainAnnotatedField().name(),
                    fieldName);
            field = index.annotatedField(fieldVersion);
        }
        return field == null ? Optional.empty() : Optional.of(field);
    }

    /**
     * Given a JSON config, instantiate the HitGroupScorer.
     *
     * @param field field we're searching
     * @param jsonScorerConfig JSON object with name, type and parameters for the scorer
     * @return scorer
     */
    private static HitGroupScorer getHitGroupScorerFromJsonParam(AnnotatedField field, String jsonScorerConfig) {
        try {
            Map<String, Object> config = (Map<String, Object>)Json.getJsonObjectMapper().readValue(jsonScorerConfig,
                    Map.class);

            // HitGroupScorer expects Query and TextPattern, so parse those from the string values in the config if needed
            Map<String, Object> configParsed = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : config.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                if (key.equals(HitGroupCollocationScorer.KEY_DOC_FILTER) && value instanceof String) {
                    // Parse doc filter query into a Query object
                    value = BlsUtils.parseFilter(field.index(), value.toString(),
                            WsParam.FILTER_LANGUAGE.getDefaultString());
                } else if (key.equals(HitGroupCollocationScorer.KEY_PATTERN) && value instanceof String) {
                    // Parse BCQL pattern into a TextPattern object
                    value = BcqlQueryLanguageParser.parseQuery(value.toString());
                } else if (key.equals(HitGroupCollocationScorer.KEY_GROUP_BY) && value instanceof String) {
                    // Parse BCQL pattern gap data into a list of maps
                    value = ParamUtil.getGroupBy(WebserviceOperation.HITS, field, value.toString(), null);
                    if (value == null)
                        value = new HitPropertyHitText(field.index(), field.mainAnnotation(), MatchSensitivity.INSENSITIVE);
                }
                configParsed.put(key, value);
            }

            return HitGroupScorer.fromConfig(field, configParsed);
        } catch (JsonProcessingException e) {
            throw new BadRequest("INVALID_SCORER",
                    "The scorer parameter does not have the correct JSON structure, please consult the documentation: "
                            + e.getMessage(), e);
        }
    }

    public static HitGroupScorer getHitGroupScorer(AnnotatedField field, String scorer) {
        return Optional.ofNullable(scorer)
                .map(config -> getHitGroupScorerFromJsonParam(field, config))
                .orElse(HitGroupScorer.NONE);
    }

    public static @Nullable HitProperty getGroupBy(WebserviceOperation operation, AnnotatedField annotatedField,
            String groupBySpec, ContextSize context) {
        HitProperty groupBy = null;
        if (!StringUtils.isEmpty(groupBySpec) && !operation.isDocsOperation()) {
            // Hits grouping requested
            try {
                groupBy = HitProperty.deserialize(annotatedField, groupBySpec, context);
            } catch (IllegalArgumentException e) {
                // leads to throw below
            }
            if (groupBy == null)
                throw new BadRequest("UNKNOWN_GROUP_PROPERTY", "Unknown group property '" + groupBySpec + "'.");
        }
        return groupBy;
    }

    public static Query filterQuery(QueryParams qpar) throws BlsException {
        return filterQuery(qpar.getCorpusRef(), qpar.get(WsParam.FILTER_LANGUAGE),
                qpar.get(WsParam.FILTER),
                qpar.get(WsParam.DOC_PID));
    }

    /**
     * Parse the filter parameter (document filter query).
     *
     * Uses docPid (if specified), otherwise filter/filterLang.
     *
     * @param corpusRef corpus we're searching
     * @param filterLang filter query language (e.g. "lucene")
     * @param filterQuery filter query string
     * @param docPid filter on this specific document (ignore filterQuery)
     * @return document filter query, or null if none specified
     */
    public static Query filterQuery(QueryParams.CorpusRefByName corpusRef, String filterLang, String filterQuery, String docPid) throws BlsException {
        BlackLabIndex index = corpusRef.index();
        Query result = null;
        if (!StringUtils.isEmpty(docPid)) {
            // Only hits in 1 doc (for highlighting)
            int luceneDocId = index.getDocIdFromPid(docPid);
            if (luceneDocId < 0)
                throw new NotFound("DOC_NOT_FOUND", "Document with pid '" + docPid + "' not found.");
            result = new SingleDocIdFilter(luceneDocId);
        } else if (!StringUtils.isEmpty(filterQuery)) {
            result = BlsUtils.parseFilter(index, filterQuery, filterLang);
        }
        return result;
    }

    public static ConcordanceType getConcordanceType(String parUseContent) {
        return parUseContent.equals("orig") ? ConcordanceType.CONTENT_STORE : ConcordanceType.FORWARD_INDEX;
    }

    public static ApiVersion getApiVersion(String parApi) {
        ApiVersion apiVersion = ApiVersion.fromValue(parApi);
        if (apiVersion.getMajor() <= 3)
            throw new UnsupportedOperationException("API version " + apiVersion + " is no longer supported");
        return apiVersion;
    }

    public static WebserviceOperation getOperation(QueryParams qpar) throws BlsException {
        return determineOperation(qpar.get(WsParam.OPERATION), qpar.opt(WsParam.GROUP_BY).isPresent(), qpar.opt(
                WsParam.VIEW_GROUP).isPresent());
    }

    public static WebserviceOperation getOperation(String parOperation, boolean hasGroupBy, boolean hasViewGroup) {
        return determineOperation(parOperation, hasGroupBy, hasViewGroup);
    }

    protected static @NonNull WebserviceOperation determineOperation(String strOp, boolean hasGroupBy, boolean hasViewGroup) {
        WebserviceOperation op = WebserviceOperation.fromValue(strOp)
                .orElseThrow(() -> new UnsupportedOperationException("Unsupported operation '" + strOp + "'"));

        // BLS has /hits and /docs paths for both ungrouped and grouped operations, so the two WebserviceOperations
        // are kind of interchangeable at the moment (the proxy will only send op=hits or op=docs, even for grouped
        // requests).
        // Here we make sure we send the specific value appropriate to the rest of the parametesr, so responses are
        // consistent (important for CI testing, among other things)
        boolean isGroupResponse = hasGroupBy && !hasViewGroup;
        if (op == WebserviceOperation.DOCS || op == WebserviceOperation.DOCS_GROUPED) {
            op = isGroupResponse ? WebserviceOperation.DOCS_GROUPED : WebserviceOperation.DOCS;
        } else if (op == WebserviceOperation.HITS || op == WebserviceOperation.HITS_GROUPED) {
            op = isGroupResponse ? WebserviceOperation.HITS_GROUPED : WebserviceOperation.HITS;
        }
        return op;
    }

    static Map<WsParam, Object> getTypedParams(WebserviceOperation operation, String json) throws JsonProcessingException {
        JsonNode jsonNode = Json.getJsonObjectMapper().readTree(json);
        if (!jsonNode.isObject())
            throw new IllegalArgumentException("Expected JSON object node");
        ObjectNode jsonObject = (ObjectNode) jsonNode;
        Map<WsParam, Object> typedParams = new EnumMap<>(WsParam.class);
        Iterator<Map.Entry<String, JsonNode>> it = jsonObject.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> entry = it.next();
            Optional<WsParam> optPar = WsParam.fromValue(entry.getKey());
            optPar.ifPresent(webserviceParameter -> {
                typedParams.put(webserviceParameter,
                        jsonValueToObject(entry.getValue()));
            });
        }
        if (operation != null)
            typedParams.put(WsParam.OPERATION, operation.value());
        return typedParams;
    }

    private static Object jsonValueToObject(JsonNode jsonNode) {
        if (jsonNode instanceof ArrayNode arrayNode) {
            return arrayNodeToArray(arrayNode);
        } else if (jsonNode instanceof ObjectNode objectNode) {
            return objectNodeToMap(objectNode);
        } else if (jsonNode.isValueNode()) {
            if (jsonNode.isTextual())
                return jsonNode.asText();
            else if (jsonNode.isInt())
                return jsonNode.asInt();
            else if (jsonNode.isNumber())
                return jsonNode.asDouble();
            else if (jsonNode.isBoolean())
                return jsonNode.asBoolean();
            throw new IllegalArgumentException("Unexpected JSON value type: " + jsonNode.getNodeType());
        } else {
            throw new IllegalArgumentException("Unexpected JSON type (not array or value): " + jsonNode.getNodeType());
        }
    }

    private static Map<String, Object> objectNodeToMap(ObjectNode objectNode) {
        Map<String, Object> map = new HashMap<>();
        Iterator<Map.Entry<String, JsonNode>> it = objectNode.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> entry = it.next();
            map.put(entry.getKey(), jsonValueToObject(entry.getValue()));
        }
        return map;
    }

    private static Object[] arrayNodeToArray(ArrayNode array) {
        List<Object> properties = new ArrayList<>();
        for (int index = 0; index < array.size(); index++) {
            JsonNode value = array.get(index);
            if (!value.isValueNode())
                throw new IllegalArgumentException("Expected array items to be value nodes");
            properties.add(value.asText());
        }
        return properties.toArray(new Object[0]);
    }

    public static boolean includeSubcorpusSize(QueryParams qpar) {
        return qpar.getBool(WsParam.SUBCORPUS_SIZE) || qpar.getBool(WsParam.INCLUDE_TOKEN_COUNT);
    }
}
