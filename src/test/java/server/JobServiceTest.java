package server;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.dar316.contract.JobType;
import org.dar316.server.JobRecord;
import org.dar316.server.JobService;
import org.dar316.server.JobStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

public class JobServiceTest {

    @TempDir
    Path tempDir;

    private Path dataDir;
    private Path uploadsDir;
    private Path jobsDir;

    private JobStore store;
    private JobService service;

    @BeforeEach
    void setUp() throws IOException {
        dataDir = tempDir.resolve("data").toAbsolutePath().normalize();
        uploadsDir = dataDir.resolve("upload");
        jobsDir = dataDir.resolve("jobs");

        // Simple process dummy: does not read data and does not require Python libraries.
        Path script = tempDir.resolve("test_translator.py");
        Files.writeString(
                script,
                "print('test translator completed')\n",
                StandardCharsets.UTF_8
        );

        var objectMapper = new ObjectMapper().findAndRegisterModules();
        store = new JobStore(
                dataDir.toString(),
                objectMapper
        );
        String python = System.getProperty("translator.python", "python3");

        service = new JobService(
                dataDir.toString(),
                python,
                script.toAbsolutePath().toString(),
                1,
                store
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "../../injected.epub",
            "folder/injected.epub",
            "folder\\injected.epub"
    })
    void storesUploadUnderGeneratedNameInsteadOfClientFilename(
        String originalFilename) throws IOException {

        byte[] content = minimalEpub();
        MockMultipartFile file = upload(originalFilename, content);

        JobRecord submitted = service.submit(
                file,
                JobType.PREPARE,
                List.of(),
                List.of()
        );

        assertDoesNotThrow(() -> UUID.fromString(submitted.jobId()));

        Path expectedPath = uploadsDir.resolve(submitted.jobId() + ".epub");
        Path actualPath = Path.of(submitted.uploadPath())
                .toAbsolutePath()
                .normalize();

        assertEquals(expectedPath, actualPath);
        assertTrue(Files.isRegularFile(actualPath, LinkOption.NOFOLLOW_LINKS));
        assertArrayEquals(content, Files.readAllBytes(actualPath));

        JobRecord finished = awaitFinished(submitted.jobId());
        assertEquals("SUCCEEDED", finished.status(), () -> "Job ended with status " + finished.status());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "../escape.xhtml",
            "OEBPS/../../escape.xhtml",
            "OEBPS\\escape.xhtml"
    })
    void rejectsUnsafeEntryAndRemovesTemporaryUpload(String entryName) throws Exception {
        MockMultipartFile file = upload(
                "book.epub",
                zipWithEntry(entryName)
        );

        assertThrows(IllegalArgumentException.class, () ->
                service.submit(file, JobType.PREPARE, List.of(), List.of()));

        assertNoUploadsOrJobRecords();
    }

    @Test
    void rejectsNonZipContentAndRemovesTemporaryUpload() throws Exception {
        MockMultipartFile file = upload(
                "book.epub",
                "This is not valid ZIP archive".getBytes(StandardCharsets.UTF_8)
        );

        assertThrows(IllegalArgumentException.class, () ->
                service.submit(file, JobType.PREPARE, List.of(), List.of()));

        assertNoUploadsOrJobRecords();
    }

    @Test
    void rejectsWrongExtensionWithoutSavingFile() throws Exception {
        MockMultipartFile file = upload(
                "book.zip",
                zipWithEntry("OEBPS/ch1.xhtml")
        );

        assertThrows(IllegalArgumentException.class, () ->
                service.submit(file, JobType.PREPARE, List.of(), List.of()));

        assertNoUploadsOrJobRecords();
    }

    @Test
    void rejectsProjectDirOverrideWithoutSavingFile() throws Exception {
        MockMultipartFile file = upload(
                "book.epub",
                zipWithEntry("OEBPS/ch1.xhtml")
        );

        assertThrows(IllegalArgumentException.class, () ->
                service.submit(
                        file,
                        JobType.PREPARE,
                        List.of(),
                        List.of("--project-dir", tempDir.resolve("other").toString())
                ));

        assertNoUploadsOrJobRecords();
    }

    private static MockMultipartFile upload(String filename, byte[] content) {
        return new MockMultipartFile(
                "file",
                filename,
                "application/epub+zip",
                content
        );
    }

    private static byte[] minimalEpub() throws IOException {
        byte[] mimetype = "application/epub+zip"
                .getBytes(StandardCharsets.US_ASCII);

        ByteArrayOutputStream out = new ByteArrayOutputStream();

        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(mimetype);

            ZipEntry mimeEntry = new ZipEntry("mimetype");
            mimeEntry.setMethod(ZipEntry.STORED);
            mimeEntry.setSize(mimetype.length);
            mimeEntry.setCompressedSize(mimetype.length);
            mimeEntry.setCrc(crc.getValue());

            zip.putNextEntry(mimeEntry);
            zip.write(mimetype);
            zip.closeEntry();

            zip.putNextEntry(new ZipEntry("META-INF/container.xml"));
            zip.write("""
                <?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0"
                    xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf"
                        media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
                """.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();

            zip.putNextEntry(new ZipEntry("OEBPS/content.opf"));
            zip.write("<package/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        return out.toByteArray();
    }

    private static byte[] zipWithEntry(String entryName) throws IOException {
        var out = new ByteArrayOutputStream();

        try (var zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry(entryName));
            zip.write("<p>Hello</p>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        return out.toByteArray();
    }

    private JobRecord awaitFinished(String jobId) {
        return await("Recording the final status of the task " + jobId)
                .pollInterval(Duration.ofMillis(50))
                .atMost(Duration.ofSeconds(15))
                .until(
                        () -> store.get(jobId).orElseThrow(),
                        record -> !"RUNNING".equals(record.status())
                );
    }

    private void assertNoUploadsOrJobRecords() throws IOException {
        try (var uploads = Files.list(uploadsDir)) {
            assertEquals(0, uploads.count(),
                    "There should be no temporary file or upload");
        }
        try (var jobs = Files.list(jobsDir)) {
            assertEquals(0, jobs.count(),
                    "For the rejected file, there should be no task record");
        }
    }
}
