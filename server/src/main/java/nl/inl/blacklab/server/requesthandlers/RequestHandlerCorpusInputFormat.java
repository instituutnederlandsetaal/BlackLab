package nl.inl.blacklab.server.requesthandlers;

import nl.inl.blacklab.indexers.config.ConfigInputFormat;
import nl.inl.blacklab.search.indexmetadata.IndexMetadata;
import nl.inl.blacklab.server.datastream.DataFormat;
import nl.inl.blacklab.server.exceptions.BlsException;
import nl.inl.blacklab.server.exceptions.NotFound;
import nl.inl.blacklab.server.index.Index;
import nl.inl.blacklab.server.lib.results.ResponseStreamer;
import nl.inl.blacklab.server.lib.results.ResultInputFormat;
import nl.inl.blacklab.webservice.WebserviceOperation;

public class RequestHandlerCorpusInputFormat extends RequestHandler {

    private final boolean isXsltRequest;

    public RequestHandlerCorpusInputFormat(UserRequestBls userRequest) {
        super(userRequest, WebserviceOperation.INPUT_FORMAT_INFO);
        String path = urlPathInfo;
        while (path.endsWith("/"))
            path = path.substring(0, path.length() - 1);
        if (!path.isEmpty() && !path.equals("xslt"))
            throw new NotFound("NOT_FOUND", "Unknown input format endpoint: " + path);
        isXsltRequest = path.equals("xslt");
    }

    @Override
    public DataFormat getOverrideType() {
        return isXsltRequest ? DataFormat.XML : super.getOverrideType();
    }

    @Override
    public boolean omitBlackLabResponseRootElement() {
        return isXsltRequest;
    }

    @Override
    public int handle(ResponseStreamer rs) throws BlsException {
        Index index = index().orElseThrow(() -> new NotFound("NOT_FOUND", "Corpus '" + indexName + "' does not exist."));
        IndexMetadata metadata = index.getIndexMetadata();
        String formatContents = metadata.documentFormatConfigFileContents();
        if (formatContents == null || formatContents.isBlank()
                || formatContents.equals("(not set)") || formatContents.equals("(no config)")
                || formatContents.equals("(configuration file not available)")) {
            throw new NotFound("NOT_FOUND", "The input format configuration for corpus '" + indexName
                    + "' is not available.");
        }

        String formatName = metadata.documentFormat();
        if (formatName == null || formatName.isBlank())
            formatName = indexName;
        boolean isJson = formatContents.stripLeading().startsWith("{");
        ConfigInputFormat config = ConfigInputFormat.read(formatContents, isJson, formatName, null);
        ResultInputFormat result = new ResultInputFormat(config, isJson ? "json" : "yaml");
        if (isXsltRequest)
            rs.formatXsltResponse(result);
        else
            rs.formatInfoResponse(result);
        return HTTP_OK;
    }
}
