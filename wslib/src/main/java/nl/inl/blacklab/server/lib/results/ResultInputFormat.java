package nl.inl.blacklab.server.lib.results;

import nl.inl.blacklab.index.DocumentFormats;
import nl.inl.blacklab.index.InputFormatInfo;
import nl.inl.blacklab.indexers.config.ConfigInputFormat;
import nl.inl.blacklab.server.exceptions.NotFound;

public class ResultInputFormat {
    private final ConfigInputFormat config;
    private final String configFileType;

    ResultInputFormat(String formatName) {
        InputFormatInfo inputFormat = DocumentFormats.getFormat(formatName).orElseThrow(
                () -> new NotFound("NOT_FOUND", "Format '" + formatName + "' does not exist."));
        if (!inputFormat.isConfigurationBased())
            throw new NotFound("NOT_FOUND", "Format '" + formatName
                    + "' is not configuration-based, and therefore cannot be displayed.");
        config = inputFormat.getConfig();
        configFileType = config.getConfigFileType();
    }

    public ResultInputFormat(ConfigInputFormat config, String configFileType) {
        this.config = config;
        this.configFileType = configFileType;
    }

    public ConfigInputFormat getConfig() {
        return config;
    }

    public String getConfigFileType() {
        return configFileType;
    }

    public String getXslt() {
        return XslGenerator.generateXsltFromConfig(config);
    }

    public String getFileContents() {
        return config.getOriginalFileContents();
    }
}
