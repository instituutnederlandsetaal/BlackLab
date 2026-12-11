package nl.inl.blacklab.server.lib.results;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import nl.inl.blacklab.indexers.config.ConfigInputFormat;

import static org.junit.Assert.assertEquals;

public class TestResultInputFormat {

    private static final String YAML = """
            # original configuration
            documentPath: //doc
            annotatedFields:
              contents:
                containerPath: .
                wordPath: .//w
                annotations:
                  - name: word
                    valuePath: .
            """;

    private static final String JSON = """
            {"documentPath":"//doc","annotatedFields":{"contents":{"containerPath":".",
            "wordPath":".//w","annotations":[{"name":"word","valuePath":"."}]}}}
            """;

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void returnsOriginalInMemoryConfigurations() {
        for (String contents : new String[] { YAML, JSON }) {
            boolean isJson = contents.equals(JSON);
            ConfigInputFormat config = ConfigInputFormat.read(contents, isJson, "test", null);
            ResultInputFormat result = new ResultInputFormat(config, isJson ? "json" : "yaml");
            assertEquals(contents, result.getFileContents());
        }
    }

    @Test
    public void returnsOriginalFileBackedConfiguration() throws Exception {
        File file = temporaryFolder.newFile("test.blf.yaml");
        Files.writeString(file.toPath(), YAML, StandardCharsets.UTF_8);
        ConfigInputFormat config = ConfigInputFormat.read(file, "test");
        ResultInputFormat result = new ResultInputFormat(config, "yaml");
        assertEquals(YAML, result.getFileContents());
    }
}
