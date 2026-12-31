package contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.dar316.contract.*;
import org.dar316.contract.TranslatorCommand.Option;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JobRunnerTest {

    private static Path python;

    @BeforeAll
    static void resolvePython() {
        Assumptions.assumeFalse(Boolean.getBoolean("translator.skipStub"));
        for (String candidate : List.of(
                System.getProperty("translator.python", "python3"), "python3", "python")) {
            if (canRun(candidate)) {
                python = Path.of(candidate);
                return;
            }
        }
        fail("Nie znaleziono interpretera Pythona 3 (python3/python)");
    }

    @Test
    void one_passesExplicitProjectDirAndUsesItAsWorkingDirectory(@TempDir Path tmp) {
        Path project = tmp.resolve("projects/ksiazka");
        JobHandle handle = runner(Map.of()).start(request(JobType.PREPARE, project));

        JobResult result = handle.await();

        assertEquals(JobStatus.SUCCEEDED, result.status());
        assertEquals(python.toString(), handle.argv().get(0));
        assertEquals("-u", handle.argv().get(1));
        assertEquals(stubPath().toString(), handle.argv().get(2));
        int idx = handle.argv().indexOf(TranslatorContracts.FLAG_PROJECT_DIR);
        assertTrue(idx > 0);
        assertEquals(project.toString(), handle.argv().get(idx + 1));
        assertEquals(project, handle.workingDirectory());
        assertTrue(Files.isRegularFile(project.resolve("project.sqlite3")));
    }

    @Test
    void two_exitZeroWithTranslatedBlocksIsSuccess(@TempDir Path tmp) throws IOException {
        Path project = tmp.resolve("projects/ksiazka");
        JobResult result = runner(Map.of())
                .start(request(JobType.TRANSLATE, project, Option.RESUME))
                .await();

        assertEquals(JobStatus.SUCCEEDED, result.status());
        assertEquals(0, result.exitCode());
        ProjectState state = result.projectState().orElseThrow();
        assertEquals(6, state.paragraphsTranslated());
        assertEquals(0, state.paragraphsPending());
        assertEquals(2, state.altTranslated());
        assertTrue(Files.size(result.logFile()) > 0);
    }

    @Test
    void three_exitZeroButNothingTranslatedIsBlockedNotSuccess(@TempDir Path tmp) {
        Path project = tmp.resolve("projects/ksiazka");
        JobResult result = runner(Map.of("STUB_MODE", "noop_glossary"))
                .start(request(JobType.FULL_PIPELINE, project, Option.RESUME))
                .await();

        assertEquals(JobStatus.BLOCKED_GLOSSARY_REVIEW, result.status());
        assertEquals(0, result.exitCode());
        assertFalse(result.successful());
        assertTrue(result.status().resumable());
        assertEquals(0, result.projectState().orElseThrow().paragraphsTranslated());
    }

    @Test
    void four_failureExitCodeIsFailedWithLastErrorLine(@TempDir Path tmp) {
        Path project = tmp.resolve("projects/ksiazka");
        JobResult result = runner(Map.of("STUB_MODE", "fail"))
                .start(request(JobType.PREPARE, project))
                .await();

        assertEquals(JobStatus.FAILED, result.status());
        assertEquals(1, result.exitCode());
        assertNotNull(result.lastErrorLine());
        assertTrue(result.lastErrorLine().contains("Błąd krytyczny"), result.lastErrorLine());
    }

    @Test
    void five_interruptExitCodeIsInterruptedAndResumable(@TempDir Path tmp) {
        Path project = tmp.resolve("projects/ksiazka");
        JobResult result = runner(Map.of("STUB_MODE", "interrupt"))
                .start(request(JobType.TRANSLATE, project, Option.RESUME))
                .await();

        assertEquals(JobStatus.INTERRUPTED, result.status());
        assertEquals(130, result.exitCode());
        assertTrue(result.lastErrorLine().contains("Przerwano; zatwierdzone jednostki są w SQLite"));
        assertTrue(result.status().resumable());
    }

    @Test
    void six_cancelKillsTheProcessAndReportsCancelled(@TempDir Path tmp) {
        Path project = tmp.resolve("projects/ksiazka");
        JobHandle handle = runner(Map.of("STUB_MODE", "sleep", "STUB_SLEEP_MS", "60000"))
                .start(request(JobType.TRANSLATE, project, Option.RESUME));

        awaitLogContains(handle.logFile(), "sleep:", Duration.ofSeconds(15));
        long pid = handle.pid();
        assertTrue(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));

        handle.cancel();
        JobResult result = handle.await();

        assertEquals(JobStatus.CANCELLED, result.status());
        assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    }

    @Test
    void seven_floodOutputDoesNotDeadlock(@TempDir Path tmp) throws IOException {
        Path project = tmp.resolve("projects/ksiazka");
        JobResult result = runner(Map.of("STUB_MODE", "flood", "STUB_FLOOD_MB", "2"))
                .start(request(JobType.PREPARE, project))
                .await();

        assertEquals(JobStatus.SUCCEEDED, result.status());
        assertTrue(Files.size(result.logFile()) >= 1_000_000);
    }

    @Test
    void eight_childEnvironmentIsAnAllowlist(@TempDir Path tmp) throws IOException {
        Path project = tmp.resolve("projects/ksiazka");

        Map<String, String> parent = new LinkedHashMap<>(System.getenv());
        parent.put("TRANSLATOR_TEST_CANARY", "top-secret");

        Map<String, String> environment =
                new LinkedHashMap<>(JobRunnerConfig.allowlistEnvironment(parent));
        assertFalse(environment.containsKey("TRANSLATOR_TEST_CANARY"));
        environment.put("STUB_MODE", "env_probe");

        JobRunner runner = new JobRunner(new JobRunnerConfig(
                python, stubPath(), environment, Duration.ofSeconds(30)));
        JobResult result = runner.start(request(JobType.PREPARE, project)).await();

        assertEquals(JobStatus.SUCCEEDED, result.status());
        List<String> names = readJsonStringArray(project.resolve("env.json"));
        assertTrue(names.contains("STUB_MODE"), String.valueOf(names));
        assertFalse(names.contains("TRANSLATOR_TEST_CANARY"), String.valueOf(names));
    }

    @Test
    void nine_onlyOneActiveJobPerProject(@TempDir Path tmp) {
        Path project = tmp.resolve("projects/ksiazka");
        JobRunner runner = runner(Map.of("STUB_MODE", "sleep", "STUB_SLEEP_MS", "60000"));
        JobHandle first = runner.start(request(JobType.TRANSLATE, project, Option.RESUME));

        awaitLogContains(first.logFile(), "sleep:", Duration.ofSeconds(15));
        assertThrows(ProjectBusyException.class,
                () -> runner.start(request(JobType.TRANSLATE, project, Option.RESUME)));

        first.cancel();
        assertEquals(JobStatus.CANCELLED, first.await().status());
    }

    @Test
    void ten_timeoutKillsTheProcess(@TempDir Path tmp) {
        Path project = tmp.resolve("projects/ksiazka");
        JobHandle handle = runner(Map.of("STUB_MODE", "sleep", "STUB_SLEEP_MS", "60000"))
                .start(request(JobType.TRANSLATE, project, Option.RESUME)
                        .withTimeout(Duration.ofMillis(500)));

        JobResult result = handle.await();

        assertEquals(JobStatus.TIMED_OUT, result.status());
        assertEquals(-1, result.exitCode());
        assertFalse(ProcessHandle.of(handle.pid()).map(ProcessHandle::isAlive).orElse(false));
    }

    @Test
    void eleven_extraArgsArePassedToStubProcess(@TempDir Path tmp) {
        Path project = tmp.resolve("projects/ksiazka");

        JobHandle handle = runner(Map.of()).start(
                org.dar316.job.JobRequest.of(JobType.PREPARE, project.resolve("source.epub"), project)
                        .withExtraArgs("--request-delay", "0"));
        JobResult result = handle.await();

        assertEquals(JobStatus.SUCCEEDED, result.status());
        List<String> argv = handle.argv();
        int idx = argv.indexOf("--request-delay");
        assertTrue(idx > 0, "extraArgs muszą trafić do argv: " + argv);
        assertEquals("0", argv.get(idx + 1));
        assertEquals(argv.size() - 2, idx, "extraArgs powinny być na końcu argv");
    }

    @Test
    void twelve_invalidExtraArgsFailFastAndDoNotLeakProjectLock(@TempDir Path tmp) {
        Path project = tmp.resolve("projects/ksiazka");
        JobRunner runner = runner(Map.of());

        org.dar316.job.JobRequest bad = org.dar316.job.JobRequest.of(JobType.PREPARE, project.resolve("source.epub"), project)
                .withExtraArgs("--project-dir", tmp.resolve("inny").toString());

        assertThrows(IllegalArgumentException.class, () -> runner.start(bad));
        assertThrows(IllegalArgumentException.class, () -> runner.start(bad));

        JobResult ok = runner.start(
                org.dar316.job.JobRequest.of(JobType.PREPARE, project.resolve("source.epub"), project)).await();
        assertEquals(JobStatus.SUCCEEDED, ok.status());
    }

    private static JobRunner runner(Map<String, String> stubEnvironment) {
        Map<String, String> environment =
                new LinkedHashMap<>(JobRunnerConfig.allowlistEnvironment(System.getenv()));
        environment.putAll(stubEnvironment);
        return new JobRunner(new JobRunnerConfig(python, stubPath(), environment, Duration.ofSeconds(30)));
    }

    private static org.dar316.job.JobRequest request(JobType type, Path projectDir, Option... options) {
        return org.dar316.job.JobRequest.of(type, projectDir.resolve("source.epub"), projectDir, options);
    }

    private static Path stubPath() {
        try {
            Path script = Path.of(Objects.requireNonNull(
                    JobRunnerTest.class.getResource("/resources/translator-stub/fake_translator.py"),
                    "Brak translator-stub/fake_translator.py w zasobach").toURI()).toAbsolutePath();
            assertTrue(Files.isRegularFile(script.resolveSibling("schema.sql")),
                    "schema.sql musi leżeć obok fake_translator.py");
            return script;
        } catch (Exception e) {
            throw new IllegalStateException("Nie udało się zlokalizować atrapy translatora", e);
        }
    }

    private static boolean canRun(String command) {
        try {
            Process process = new ProcessBuilder(command, "--version")
                    .redirectErrorStream(true).start();
            return process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void awaitLogContains(Path logFile, String needle, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            try {
                if (Files.isRegularFile(logFile)
                        && Files.readString(logFile, StandardCharsets.UTF_8).contains(needle)) {
                    return;
                }
                Thread.sleep(25);
            } catch (IOException ignored) {
                // Log może być w trakcie tworzenia — ponawiamy do upływu terminu.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        fail("Log " + logFile + " nie zawiera '" + needle + "' w " + timeout);
    }

    private static List<String> readJsonStringArray(Path file) throws IOException {
        String content = Files.readString(file, StandardCharsets.UTF_8);
        List<String> values = new ArrayList<>();
        Matcher matcher = Pattern.compile("\"([^\"]+)\"").matcher(content);
        while (matcher.find()) {
            values.add(matcher.group(1));
        }
        return values;
    }

}
