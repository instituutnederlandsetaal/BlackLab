package nl.inl.blacklab.plugins;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import org.apache.lucene.document.Document;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.StoredFields;

import nl.inl.blacklab.exceptions.PluginException;
import nl.inl.blacklab.plugins.param.PBoolean;
import nl.inl.blacklab.plugins.param.PString;
import nl.inl.blacklab.plugins.param.PluginParam;
import nl.inl.blacklab.plugins.param.PluginParams;
import nl.inl.blacklab.search.BlackLabIndex;
import nl.inl.blacklab.search.BlackLabIndexWriter;
import nl.inl.blacklab.search.DocTask;
import nl.inl.util.StringUtil;

/** Reads a list of PIDs and removes documents from the index that are not on the list.
 *
 * Useful to propagate removals while synchronizing a BlackLab index with e.g. a
 * document database.
 * (a separate synchronization step would detect new and updated documents and upsert
 * those)
 */
public class RemoveDocIfNotInList extends DocTaskType {

    private PluginParam parToKeepFile;
    private PluginParam parToAddFile;
    private PluginParam parOkayToRemoveMany;
    private PluginParam parVerbose;
    private PluginParam parDryRun;

    @Override
    public void initialize() throws PluginException {
        parToKeepFile = addParam(PString.matching("toKeepFile", StringUtil.REGEX_ANY_NON_EMPTY_VALUE, true));
        parToAddFile = addParam(PString.matching("toAddFile", StringUtil.REGEX_ANY_NON_EMPTY_VALUE));
        parOkayToRemoveMany = addParam(PBoolean.optional("okayToRemoveMany"));
        parVerbose = addParam(PBoolean.optional("verbose"));
        parDryRun = addParam(PBoolean.optional("dryRun"));
    }

    @Override
    public DocTask docTask(BlackLabIndex index, PluginParams args) {
        BlackLabIndexWriter indexWriter = (BlackLabIndexWriter) index;

        File toKeepFile = new File(args.getString(parToKeepFile).orElseThrow());
        if (!toKeepFile.exists())
            throw new IllegalArgumentException("To-keep file " + toKeepFile + " does not exist.");
        if (!toKeepFile.canRead())
            throw new IllegalArgumentException("To-keep file " + toKeepFile + " is not readable.");
        File toAddFile = args.containsParam(parToAddFile) ?
                new File(args.getString(parToAddFile).orElseThrow()) : null;
        boolean okayToRemoveMany = args.getBoolean(parOkayToRemoveMany, false);
        boolean verbose = args.getBoolean(parVerbose, false);
        boolean dryRun = args.getBoolean(parDryRun, false);

        return new DocTask() {
            /** All PIDs to keep */
            Set<String> pidsToKeep;

            /** PIDs found that were not in the "to keep" list and should therefore be removed */
            final Set<String> pidsToRemove = new HashSet<>();

            /** Name of this index' PID field. */
            String pidField;

            @Override
            public void initializeTask() {
                pidField = indexWriter.metadata().metadataFields().pidField().name();

                // Make sure our hash table is large enough that it won't reallocate
                long fileSize = toKeepFile.length();
                int numberOfPids = (int) (fileSize / 31);
                int initialCapacity = numberOfPids * 3 / 2; // initial capacity with load factor 0.75
                pidsToKeep = new HashSet<>(initialCapacity);

                // Read the set of PIDs
                try (Reader reader = new BufferedReader(new FileReader(toKeepFile, StandardCharsets.UTF_8))) {
                    String line;
                    try (BufferedReader br = new BufferedReader(reader)) {
                        while ((line = br.readLine()) != null) {
                            line = line.trim();
                            if (!line.isEmpty())
                                pidsToKeep.add(line);
                        }
                    }
                } catch (Exception e) {
                    throw new IllegalStateException("Error reading PIDS-to-keep file: " + toKeepFile, e);
                }
            }

            @Override
            public void finishTask() {
                int numberOfDocs = indexWriter.writer().getNumberOfDocs();
                if (!okayToRemoveMany && pidsToRemove.size() > numberOfDocs / 10) {
                    // Something seems wrong; don't mess up the index
                    throw new IllegalStateException("Would remove " + pidsToRemove.size() +  " of " +
                            numberOfDocs + " documents. Refusing to remove more than 10% of documents unless " +
                            "you specify okayToRemoveMany=true");
                }

                System.out.println("Removing " + pidsToRemove.size() + " documents from the index...");
                for (String pid: pidsToRemove) {
                    if (!dryRun)
                        indexWriter.deleteDocumentByPid(pid);
                    if (verbose)
                        System.out.println("  " + pid);
                }

                // If pidsToAddFile configured: write list of PIDs-to-keep that aren't already in the index
                if (toAddFile != null) {
                    System.out.println(pidsToKeep.size() + " from toKeepFile were not found in the index (written to " + toAddFile + ")");
                    try (Writer writer = new BufferedWriter(
                            new FileWriter(toAddFile, StandardCharsets.UTF_8))) {
                        for (String pid: pidsToKeep) {
                            writer.write(pid);
                            writer.write("\n");
                        }
                    } catch (Exception e) {
                        throw new IllegalStateException("Error writing PIDS-to-add file: " + toAddFile, e);
                    }
                } else if (verbose) {
                    if (pidsToKeep.isEmpty())
                        System.out.println("All PIDs from toKeepFile were found in the index.");
                    else  {
                        System.out.println(pidsToKeep.size() + " documents from toKeepFile were not found in the index:");
                        for (String pid: pidsToKeep) {
                            System.out.println("  " + pid);
                        }
                    }
                }
            }

            @Override
            public SegmentTask segmentDocTask(LeafReaderContext segment) {
                // Get the stored fields reader once per segment, not for every document
                StoredFields storedFields;
                try {
                    storedFields = segment.reader().storedFields();
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
                return segmentDocId -> {
                    try {
                        Document document = storedFields.document(segmentDocId, Set.of(pidField));
                        String pid = document.get(pidField);
                        if (!pidsToKeep.contains(pid))
                            pidsToRemove.add(pid);
                        else
                            pidsToKeep.remove(pid);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                };
            }
        };
    }
}
