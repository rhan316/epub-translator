package integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.dar316.contract.JobType;
import org.dar316.contract.TranslatorCommand.Option;
import org.dar316.contract.*;
import org.dar316.job.JobRequest;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RealTranslatorOfflineTest {

    private static final String POLISH_BLOCK =
            "Kontener przetwarza przychodzące żądania i zapisuje wyniki w bazie danych do późniejszej weryfikacji.";

    private static final Pattern USER_MESSAGE = Pattern.compile(
            "\"role\":\\s*\"user\",\\s*\"content\":\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Pattern TEXT_FIELD = Pattern.compile("\"tag\":");
    private static final Pattern TEXT_VALUE = Pattern.compile("\"text\":\\s*\"((?:\\\\.|[^\"\\\\])*)\"");

    private static Path python;
    private static Path coreScript;
    private static Path wrapperScript;

    @BeforeAll
    static void checkEnvironment() throws Exception {
        // Python: 1) -Dtranslator.python, 2) zmienna TRANSLATOR_PYTHON, 3) .venv projektu, 4) python3 z PATH
        String pythonProp = System.getProperty("translator.python",
                System.getenv().getOrDefault("TRANSLATOR_PYTHON", ""));
        Path venvPython = Path.of(System.getProperty("user.dir"), ".venv", "bin", "python");
        if (!pythonProp.isBlank()) {
            python = Path.of(pythonProp);
        } else if (Files.isExecutable(venvPython)) {
            python = venvPython;
        } else {
            python = Path.of("python3");
        }

        // Skrypt: 1) -Dtranslator.core, 2) zmienna TRANSLATOR_CORE, 3) root projektu, 4) ~/Pulpit/translate_tech/...
        String coreProp = System.getProperty("translator.core",
                System.getenv().getOrDefault("TRANSLATOR_CORE", ""));
        List<Path> candidates = new ArrayList<>();
        if (!coreProp.isBlank()) {
            candidates.add(Path.of(coreProp));
        } else {
            candidates.add(Path.of("tech_book_epub_translator_v5.py"));
            candidates.add(Path.of(System.getProperty("user.home"),
                    "Pulpit", "translate_tech", "tech_book_epub_translator_v5.py"));
        }
        Path found = candidates.stream()
                .map(p -> p.toAbsolutePath().normalize())
                .filter(Files::isRegularFile)
                .findFirst()
                .orElse(null);
        assertNotNull(found, "Nie znaleziono tech_book_epub_translator_v5.py — sprawdzone: " + candidates);
        coreScript = found;

        wrapperScript = Path.of(Objects.requireNonNull(
                        RealTranslatorOfflineTest.class.getResource("/resources/translator-stub/offline_translator.py"),
                        "Brak offline_translator.py na classpath (katalog translator-stub)")
                .toURI()).toAbsolutePath();

        Process proc = new ProcessBuilder(python.toString(), "-c", "import requests, lxml")
                .redirectErrorStream(true).start();
        String out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(proc.waitFor(20, TimeUnit.SECONDS) && proc.exitValue() == 0,
                "Python " + python + " nie ma pakietów requests/lxml. Zainstaluj je: "
                        + python + " -m pip install requests lxml\n" + out);
    }

    @Test
    void one_prepareCreatesRealDatabaseWithoutCallingLlm(@TempDir Path tmp) throws IOException {
        try (FakeLlm llm = new FakeLlm()) {
            Path projectDir = tmp.resolve("projekt");
            writeMinimalEpub(projectDir.resolveSibling("source.epub"));

            JobResult result = runner(llm).start(job(JobType.PREPARE, projectDir,
                    Option.NO_EPUB_UTILS_VALIDATION)).await();

            assertEquals(JobStatus.SUCCEEDED, result.status(), () -> "log: " + safeTail(result.logFile()));
            ProjectState state = result.projectState().orElseThrow();
            assertTrue(state.paragraphsTotal() >= 4, "oczekiwano bloków z 4 akapitów: " + state);
            assertEquals(state.paragraphsTotal(), state.paragraphsPending());
            assertEquals(0, llm.requests.get(), "--prepare nie powinien wołać LLM");
        }
    }

    @Test
    void two_translateUsesFakeLlmAndPersistsTranslatedBlocksInSqlite(@TempDir Path tmp) throws IOException {
        try (FakeLlm llm = new FakeLlm()) {
            Path projectDir = tmp.resolve("projekt");
            writeMinimalEpub(projectDir.resolveSibling("source.epub"));

            JobRunner runner = runner(llm);
            JobResult prepared = runner.start(job(JobType.PREPARE, projectDir,
                    Option.NO_EPUB_UTILS_VALIDATION)).await();
            assertEquals(JobStatus.SUCCEEDED, prepared.status(), () -> safeTail(prepared.logFile()));

            JobResult translated = runner.start(job(JobType.TRANSLATE, projectDir,
                    Option.RESUME,
                    Option.NO_EPUB_UTILS_VALIDATION,
                    Option.NO_JSON_REPAIR,
                    Option.NO_LLM_XML_REPAIR,
                    Option.NO_XML_REPAIR_MODEL)).await();

            assertEquals(JobStatus.SUCCEEDED, translated.status(), () -> safeTail(translated.logFile()));
            ProjectState state = translated.projectState().orElseThrow();
            assertTrue(state.paragraphsTranslated() > 0, String.valueOf(state.paragraphCounts()));
            assertEquals(0, state.paragraphsPending());
            assertTrue(llm.requests.get() > 0, "serwer LLM powinien dostać zapytania");
            assertTrue(llm.authHeaders.contains("Bearer test-key"),
                    "skrypt miał wysłać klucz ze środowiska jako Bearer token");
        }
    }

    @Test
    void three_http400FromLlmFailsWithExitCodeOne(@TempDir Path tmp) throws IOException {
        try (FakeLlm llm = new FakeLlm()) {
            Path projectDir = tmp.resolve("projekt");
            writeMinimalEpub(projectDir.resolveSibling("source.epub"));

            JobRunner runner = runner(llm);
            assertEquals(JobStatus.SUCCEEDED, runner.start(job(JobType.PREPARE, projectDir,
                    Option.NO_EPUB_UTILS_VALIDATION)).await().status());

            llm.mode = "bad_request";
            JobResult result = runner.start(job(JobType.TRANSLATE, projectDir,
                    Option.RESUME,
                    Option.NO_EPUB_UTILS_VALIDATION,
                    Option.NO_JSON_REPAIR,
                    Option.NO_LLM_XML_REPAIR,
                    Option.NO_XML_REPAIR_MODEL)).await();

            assertEquals(JobStatus.FAILED, result.status(), () -> safeTail(result.logFile()));
            assertEquals(1, result.exitCode());
            assertNotNull(result.lastErrorLine());
        }
    }

    @Test
    void four_cancelDuringSlowLlmCallKillsPythonProcess(@TempDir Path tmp) throws Exception {
        try (FakeLlm llm = new FakeLlm()) {
            Path projectDir = tmp.resolve("projekt");
            writeMinimalEpub(projectDir.resolveSibling("source.epub"));

            JobRunner runner = runner(llm);
            assertEquals(JobStatus.SUCCEEDED, runner.start(job(JobType.PREPARE, projectDir,
                    Option.NO_EPUB_UTILS_VALIDATION)).await().status());

            llm.mode = "slow";
            JobHandle handle = runner.start(job(JobType.TRANSLATE, projectDir,
                    Option.RESUME,
                    Option.NO_EPUB_UTILS_VALIDATION,
                    Option.NO_JSON_REPAIR,
                    Option.NO_LLM_XML_REPAIR,
                    Option.NO_XML_REPAIR_MODEL));

            awaitCondition(() -> llm.requests.get() > 0, Duration.ofSeconds(15));
            long pid = handle.pid();
            handle.cancel();
            JobResult result = handle.await();

            assertEquals(JobStatus.CANCELLED, result.status());
            assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false),
                    "proces Pythona powinien być zabity po anulowaniu");
        }
    }

    // --- pomocnicze ---------------------------------------------------------

    private static JobRunner runner(FakeLlm llm) {
        Map<String, String> env = new LinkedHashMap<>(JobRunnerConfig.allowlistEnvironment(System.getenv()));
        env.put("OPENROUTER_API_KEY", "test-key");
        env.put("TRANSLATOR_CORE_SCRIPT", coreScript.toString());
        env.put("FAKE_LLM_URL", llm.url());
        return new JobRunner(new JobRunnerConfig(python, wrapperScript, env, Duration.ofSeconds(90)));
    }

    private static JobRequest job(JobType type, Path projectDir, Option... options) {
        return JobRequest.of(type, projectDir.resolveSibling("source.epub"), projectDir, options)
                .withExtraArgs("--request-delay", "0");
    }

    private static void writeMinimalEpub(Path target) throws IOException {
        Files.createDirectories(target.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            put(zip, "mimetype", "application/epub+zip");
            put(zip, "META-INF/container.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                    </container>
                    """);
            put(zip, "OEBPS/content.opf", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:identifier id="bookid">offline-test-1</dc:identifier>
                        <dc:title>Offline Test Book</dc:title>
                        <dc:language>en</dc:language>
                      </metadata>
                      <manifest><item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest>
                      <spine><itemref idref="ch1"/></spine>
                    </package>
                    """);
            put(zip, "OEBPS/ch1.xhtml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <html xmlns="http://www.w3.org/1999/xhtml"><head><title>Chapter</title></head><body>
                      <p>The server processes incoming client requests and stores the results in a relational database.</p>
                      <p>System administrators configure network interfaces and monitor active connections every day.</p>
                      <p>A backup script archives important files and copies them to a remote storage location nightly.</p>
                      <p>Users can download the generated report from the dashboard after the background task finishes.</p>
                    </body></html>
                    """);
        }
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static void awaitCondition(java.util.function.BooleanSupplier condition, Duration timeout)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50);
        }
        throw new IllegalStateException("Warunek nie został spełniony w " + timeout);
    }

    private static String safeTail(Path logFile) {
        try {
            if (!Files.isRegularFile(logFile)) {
                return "<brak pliku logu>";
            }
            byte[] bytes = Files.readAllBytes(logFile);
            int from = Math.max(0, bytes.length - 4000);
            return new String(bytes, from, bytes.length - from, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "<błąd odczytu logu>";
        }
    }

    private static String escapeJson(String value) {
        StringBuilder sb = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static String unescapeJson(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\' || i + 1 >= value.length()) {
                sb.append(c);
                continue;
            }
            char next = value.charAt(++i);
            switch (next) {
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'u' -> {
                    sb.append((char) Integer.parseInt(value.substring(i + 1, i + 5), 16));
                    i += 4;
                }
                default -> sb.append(next);
            }
        }
        return sb.toString();
    }

    /** Minimalny lokalny serwer udający endpoint /chat/completions OpenRoutera. */
    private static final class FakeLlm implements AutoCloseable {

        private final HttpServer server;
        private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        private final AtomicInteger requests = new AtomicInteger();
        private final Set<String> authHeaders = ConcurrentHashMap.newKeySet();
        private volatile String mode = "ok";

        FakeLlm() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(executor);
            server.createContext("/", this::handle);
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/chat/completions";
        }

        private void handle(HttpExchange exchange) throws IOException {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.incrementAndGet();
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (auth != null) {
                authHeaders.add(auth);
            }

            try {
                if ("slow".equals(mode)) {
                    Thread.sleep(15_000);
                    respond(exchange, 200, completionEnvelope("{\"translations\":[\"" + POLISH_BLOCK + "\"]}"));
                    return;
                }
                if ("bad_request".equals(mode)) {
                    respond(exchange, 400, "{\"error\":{\"message\":\"fake bad request\",\"code\":400}}");
                    return;
                }

                String userPrompt = extractUserPrompt(body);
                List<String> wires = new ArrayList<>();
                Matcher textMatcher = TEXT_VALUE.matcher(userPrompt);
                while (textMatcher.find()) {
                    wires.add(unescapeJson(textMatcher.group(1)));
                }
                // Gdyby bloków było mniej niż wykrytych pól (nie powinno się zdarzyć), uzupełnij zapasowo:
                int blocks = 0;
                Matcher m = TEXT_FIELD.matcher(userPrompt);
                while (m.find()) {
                    blocks++;
                }
                while (wires.size() < blocks) {
                    wires.add("");
                }

                StringBuilder inner = new StringBuilder("{\"translations\":[");
                for (int i = 0; i < blocks; i++) {
                    if (i > 0) {
                        inner.append(',');
                    }
                    String translation = "Przetłumaczono (" + (i + 1) + "): " + wires.get(i);
                    inner.append('\"').append(escapeJson(translation)).append('\"');
                }
                inner.append("]}");
                respond(exchange, 200, completionEnvelope(inner.toString()));

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                respond(exchange, 500, "{\"error\":{\"message\":\"stub internal error\"}}");
            }
        }

        private static String completionEnvelope(String contentJson) {
            return "{\"choices\":[{\"index\":0,\"finish_reason\":\"stop\",\"message\":"
                    + "{\"role\":\"assistant\",\"content\":\"" + escapeJson(contentJson) + "\"}}]}";
        }

        private static String extractUserPrompt(String requestBody) {
            Matcher m = USER_MESSAGE.matcher(requestBody);
            String last = null;
            while (m.find()) {
                last = m.group(1);
            }
            return last == null ? "" : unescapeJson(last);
        }

        private static void respond(HttpExchange exchange, int status, String json) {
            try {
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            } catch (IOException ignored) {
                // Klient (proces Pythona) mógł zostać zabity przed zakończeniem odpowiedzi.
            }
        }

        @Override
        public void close() {
            server.stop(0);
            executor.close();
        }
    }
}