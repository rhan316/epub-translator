package integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.dar316.EpubTranslatorApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = EpubTranslatorApplication.class)
@AutoConfigureMockMvc
public class JobControllerApiTest {

    private static final Path BASE_DIR = Path.of("target", "api-test-" + UUID.randomUUID());
    private static final Set<String> TERMINAL_STATUSES = Set.of(
            "SUCCEEDED",
            "BLOCKED_GLOSSARY_REVIEW",
            "FAILED",
            "INTERRUPTED",
            "CANCELLED",
            "TIMED_OUT"
    );

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void serverProps(DynamicPropertyRegistry registry) {
        registry.add("app.data-dir", () -> BASE_DIR.resolve("data").toString());
        registry.add("app.translator-python", () -> System.getProperty("translator.python", "python3"));
        registry.add("app.translator-script", JobControllerApiTest::apiStubPath);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "../escape.xhtml",
            "OEBPS/../../escape.xhtml",
            "/tmp/escape.xhtml",
            "OEBPS\\escape.xhtml"
    })
    void rejectsUnsafeArchiveEntry(String entryName) throws Exception {
        var epub = new MockMultipartFile(
                "file",
                "book.epub",
                "application/epub+zip",
                zipWithEntry(entryName)
        );

        mvcPerformIsBadRequest(epub, "PREPARE");
    }

    @Test
    void rejectsNonZipContent() throws Exception {
        var epub = new MockMultipartFile(
                "file",
                "book.epub",
                "application/epub+zip",
                "This is not valid ZIP".getBytes(StandardCharsets.UTF_8)
        );

        mvcPerformIsBadRequest(epub, "PREPARE");
    }

    @Test
    void uploadPrepareJobReturns202ThenReachesSucceeded() throws Exception {
        var epub = new MockMultipartFile(
                "file", "book.epub", "application/epub+zip", zipWith());

        MvcResult created = mvc.perform(multipart("/api/jobs")
                        .file(epub)
                        .param("type", "PREPARE")
                        .param("options", "NO_EPUB_UTILS_VALIDATION"))
                .andExpect(status().isAccepted())
                .andReturn();

        String jobId = objectMapper.readTree(created.getResponse().getContentAsString())
                .get("jobId").asText();
        assertNotNull(jobId);

        JsonNode finalRecord = pollUntilFinished(jobId);
        assertEquals("SUCCEEDED", finalRecord.get("status").asText(),
                finalRecord.toPrettyString());

        // GET /api/jobs zawiera zadanie na liście:
        mvc.perform(get("/api/jobs")).andExpect(status().isOk());

        // PREPARE nie buduje pliku wynikowego -> download powinien dać 404 (brak pliku) albo 409:
        mvc.perform(get("/api/jobs/{id}/download", jobId))
                .andExpect(result -> assertTrue(result.getResponse().getStatus() == 404
                        || result.getResponse().getStatus() == 409));
    }

    @Test
    void rejectsZipSlipEntry() throws Exception {
        var epub = new MockMultipartFile(
                "file",
                "book.epub",
                "application/epub+zip",
                zipWithEntry("../escape.xhtml"));

        mvcPerformIsBadRequest(epub, "PREPARE");
    }

    @Test
    void rejectsTranslateWithoutResumeOrRetranslate() throws Exception {
        var epub = new MockMultipartFile(
                "file",
                "book.epub",
                "application/epub+zip",
                zipWith()
        );

        mvcPerformIsBadRequest(epub, "TRANSLATE");
    }

    @Test
    void rejectsFileWithoutEpubExtension() throws Exception {
        var epub = new MockMultipartFile(
                "file",
                "book.zip",
                "application/zip",
                zipWith()
        );

        mvcPerformIsBadRequest(epub, "PREPARE");
    }

    @Test
    void return404ForUnknownJob() throws Exception {
        mvc.perform(get("/api/jobs/{id}/download", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsArchiveWithTooManyEntries() throws Exception {
        var out = new ByteArrayOutputStream();

        try(var zip = new ZipOutputStream(out)) {
            for (int i = 0; i < 10_001; i++) {
                zip.putNextEntry(new ZipEntry("OEBPS/file-" + i + ".xhtml"));
                zip.closeEntry();
            }
        }

        var epub = new MockMultipartFile(
                "file",
                "book.epub",
                "application/epub+zip",
                out.toByteArray()
        );

        mvcPerformIsBadRequest(epub, "PREPARE");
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

    private void mvcPerformIsBadRequest(MockMultipartFile file, String paramType) throws Exception {
        mvc.perform(multipart("/api/jobs")
                        .file(file)
                        .param("type", paramType))
                .andExpect(status().isBadRequest());
    }

    private static String apiStubPath() {
        String name = "resources/translator-stub/fake_translator.py";
        List<Path> candidates = new ArrayList<>();

        // 1) classpath – docelowo kopia z src/test/resources w target/test-classes
        URL url = JobControllerApiTest.class.getClassLoader().getResource(name);
        if (url != null && "file".equals(url.getProtocol())) {
            try {
                candidates.add(Path.of(url.toURI()).toAbsolutePath());
            } catch (URISyntaxException e) {
                throw new IllegalStateException("Nieprawidłowy URI zasobu: " + url, e);
            }
        }

        // 2) fallback – katalogi źródłowe (CWD = katalog modułu)
        candidates.add(Path.of("src/test/resources", name).toAbsolutePath());
        candidates.add(Path.of("src/test/java", name).toAbsolutePath());

        return candidates.stream()
                .filter(Files::isRegularFile)
                .findFirst()
                .map(Path::toString)
                .orElseThrow(() -> new IllegalStateException(
                        "fake_translator.py nie znaleziony. Przeszukane lokalizacje:\n"
                                + candidates.stream()
                                .map(p -> "  - " + p)
                                .reduce("", (a, b) -> a + b + "\n")));
    }


    private JsonNode pollUntilFinished(String jobId) throws Exception {
        return await("Zakończenie zadania " + jobId)
                .pollDelay(Duration.ZERO)
                .pollInterval(Duration.ofMillis(150))
                .atMost(Duration.ofSeconds(20))
                .until(
                        () -> {
                            MvcResult result = mvc.perform(
                                            get("/api/jobs/{jobId}", jobId))
                                    .andReturn();

                            int httpStatus = result.getResponse().getStatus();
                            String body = result.getResponse().getContentAsString();

                            if (httpStatus != 200) {
                                throw new IllegalStateException(
                                        "GET /api/jobs/" + jobId
                                                + " zwrócił HTTP " + httpStatus
                                                + "\nResponse body:\n" + body
                                );
                            }

                            JsonNode node = objectMapper.readTree(body);
                            if (!node.hasNonNull("status")) {
                                throw new IllegalStateException(
                                        "Brak statusu zadania " + jobId
                                                + "\nResponse body:\n" + body
                                );
                            }

                            return node;
                        },
                        node -> TERMINAL_STATUSES.contains(
                                node.get("status").asText())
                );
    }


    private static byte[] zipWith() throws IOException {
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("OEBPS/ch1.xhtml"));
            zip.write("<p>Hello</p>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return out.toByteArray();
    }
}
