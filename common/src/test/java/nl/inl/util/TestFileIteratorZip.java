package nl.inl.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertThrows;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.junit.Test;

import nl.inl.blacklab.exceptions.ErrorIndexingFile;
import nl.inl.util.fileprocessor.FileIterator;
import nl.inl.util.fileprocessor.FileReference;

public class TestFileIteratorZip {

    private static String contents(int i) {
        // Make entries large enough that reads span multiple buffers
        return ("entry " + i + " ").repeat(5000);
    }

    @Test
    public void testMissingEntryReleasesZipHandle() throws Exception {
        File dir = Files.createTempDirectory("test-zip").toFile();
        try {
            File zip = new File(dir, "metadata.zip");
            try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
                out.putNextEntry(new ZipEntry("present.xml"));
                out.write("x".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
            ZipFile handleBefore = ZipHandleManager.acquire(zip);
            ZipHandleManager.release(handleBefore);

            assertThrows(ErrorIndexingFile.class,
                    () -> FileIterator.archiveFile(FileReference.fromFile(zip), "missing.xml"));

            // Only unacquired handles are closed; if the failed lookup leaked its handle, we'd get the same one back
            ZipHandleManager.closeAllZips();
            ZipFile handleAfter = ZipHandleManager.acquire(zip);
            ZipHandleManager.release(handleAfter);
            assertNotSame(handleBefore, handleAfter);
        } finally {
            ZipHandleManager.closeAllZips();
            FileUtils.deleteQuietly(dir);
        }
    }

    @Test(timeout = 60_000)
    public void testConcurrentSingleEntryReadsFromSameZip() throws Exception {
        File dir = Files.createTempDirectory("test-zip").toFile();
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            File zip = new File(dir, "metadata.zip");
            int numberOfEntries = 50;
            try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
                for (int i = 0; i < numberOfEntries; i++) {
                    out.putNextEntry(new ZipEntry("dir/entry" + i + ".xml"));
                    out.write(contents(i).getBytes(StandardCharsets.UTF_8));
                    out.closeEntry();
                }
            }

            // Read entries concurrently through the shared zip handle
            List<Future<?>> results = new ArrayList<>();
            for (int round = 0; round < 10; round++) {
                for (int i = 0; i < numberOfEntries; i++) {
                    int entry = i;
                    results.add(executor.submit(() -> {
                        FileIterator it = FileIterator.archiveFile(FileReference.fromFile(zip),
                                "dir/entry" + entry + ".xml");
                        try {
                            FileReference file = it.next();
                            assertEquals(contents(entry), IOUtils.toString(file.getSinglePassReader()));
                        } finally {
                            it.close();
                        }
                        return null;
                    }));
                }
            }
            for (Future<?> result: results)
                result.get();
        } finally {
            executor.shutdownNow();
            ZipHandleManager.closeAllZips();
            FileUtils.deleteQuietly(dir);
        }
    }
}
