package org.dar316.contract;

import org.dar316.job.JobRequest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public final class JobRunner {

    private static final String LOG_DIR_NAME = "logs";
    private static final String DB_FILE_NAME = "project.sqlite3";
    private static final long POLL_INTERVAL_MILLIS = 50;
    private static final long KILL_GRACE_SECONDS = 2;

    private final JobRunnerConfig config;
    private final ProjectStateReader stateReader;
    private final Set<Path> activeProjects = ConcurrentHashMap.newKeySet();

    public JobRunner(JobRunnerConfig config) {
        this(config, new ProjectStateReader());
    }

    public JobRunner(JobRunnerConfig config, ProjectStateReader stateReader) {
        this.config = Objects.requireNonNull(config, "config");
        this.stateReader = Objects.requireNonNull(stateReader, "stateReader");
    }

    public JobHandle start(org.dar316.job.JobRequest request) {
        Objects.requireNonNull(request, "request");

        Path projectKey = request.projectDir().toAbsolutePath().normalize();
        if (!activeProjects.add(projectKey)) {
            throw new ProjectBusyException(projectKey);
        }

        try {
            TranslatorCommand command = new TranslatorCommand(
                    request.type(), request.epub(), request.projectDir(), request.options(), request.extraArgs());
            List<String> argv = command.toArgv(config.pythonExecutable(), config.scriptPath());

            String jobId = UUID.randomUUID().toString();
            /*
            Path logFile = request.projectDir()
                    .resolve("logs")
                    .resolve("job-" + jobId.substring(0, 8) + ".log");
            Files.createDirectories(logFile.getParent());
            */

            Files.createDirectories(request.projectDir());
            Path jobLogDir = request
                    .projectDir()
                    .toAbsolutePath()
                    .normalize()
                    .getParent()
                    .resolve("job-logs");
            Files.createDirectories(jobLogDir);
            Path logFile = jobLogDir.resolve("job-" + jobId.substring(0, 8) + ".log");

            ProcessBuilder builder = new ProcessBuilder(argv)
                    .directory(request.projectDir().toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(logFile.toFile());
            Map<String, String> environment = builder.environment();
            environment.clear();
            environment.putAll(config.environment());
            environment.putAll(request.environment());

            Process process = builder.start();
            JobHandle handle = new JobHandle(
                    jobId, process, logFile, argv, request.projectDir(), Instant.now());

            Thread.ofVirtual()
                    .name("job-" + jobId.substring(0, 8))
                    .start(() -> supervise(handle, request, projectKey));

            return handle;
        } catch (IOException e) {
            activeProjects.remove(projectKey);
            throw new UncheckedIOException("Nie udało się uruchomić skryptu translatora", e);
        } catch (RuntimeException e) {
            activeProjects.remove(projectKey);
            throw e;
        }
    }

    private void supervise(JobHandle handle, org.dar316.job.JobRequest request, Path projectKey) {
        JobResult result;
        try {
            Process process = handle.process();
            Duration timeout = Optional.ofNullable(request.timeout()).orElse(config.defaultTimeout());
            long deadline = System.nanoTime() + timeout.toNanos();

            boolean exited = false;
            while (System.nanoTime() < deadline) {
                if (handle.cancelRequested()) {
                    break;
                }
                try {
                    if (process.waitFor(POLL_INTERVAL_MILLIS, TimeUnit.MILLISECONDS)) {
                        exited = true;
                        break;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }

            boolean cancelled = handle.cancelRequested();
            boolean timedOut = !exited && !cancelled;
            if (!exited) {
                killTree(process);
            }

            int exitCode = exited ? process.exitValue() : -1;
            JobStatus status = resolveStatus(handle, request, exitCode, cancelled, timedOut);
            String lastErrorLine = status == JobStatus.FAILED || status == JobStatus.INTERRUPTED
                    ? LogTail.lastErrorLine(handle.logFile()).orElse(null)
                    : null;

            result = new JobResult(
                    handle.id(),
                    status,
                    exitCode,
                    Duration.between(handle.startedAt(), Instant.now()),
                    lastErrorLine,
                    handle.logFile(),
                    safeReadState(request.projectDir()));
        } catch (RuntimeException e) {
            result = new JobResult(
                    handle.id(),
                    handle.cancelRequested() ? JobStatus.CANCELLED : JobStatus.FAILED,
                    -1,
                    Duration.between(handle.startedAt(), Instant.now()),
                    "JobRunner: " + e.getMessage(),
                    handle.logFile(),
                    Optional.empty());
        }
        activeProjects.remove(projectKey);
        handle.complete(result);
    }

    private Optional<ProjectState> safeReadState(Path projectDir) {
        try {
            return stateReader.read(projectDir);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private JobStatus resolveStatus(JobHandle handle, JobRequest request, int exitCode,
                                    boolean cancelled, boolean timedOut) {
        if (cancelled) {
            return JobStatus.CANCELLED;
        }
        if (timedOut) {
            return JobStatus.TIMED_OUT;
        }
        return switch (ExitCode.fromProcessExit(exitCode)) {
            case SUCCESS -> resolveSuccess(handle, request);
            case ERROR, UNKNOWN -> JobStatus.FAILED;
            case INTERRUPTED, TERMINATED -> JobStatus.INTERRUPTED;
        };
    }

    private JobStatus resolveSuccess(JobHandle handle, JobRequest request) {
        if (LogTail.contains(handle.logFile(), TranslatorContracts.SIGNATURE_GLOSSARY_DRAFT_PENDING)) {
            return JobStatus.BLOCKED_GLOSSARY_REVIEW;
        }
        List<String> actionFlags = request.type().cliFlags();
        if (actionFlags.contains("--translate") || actionFlags.contains("--all")) {
            Optional<ProjectState> state = safeReadState(request.projectDir());
            if (state.isPresent()
                    && state.get().paragraphsTotal() > 0
                    && state.get().paragraphsTranslated() == 0) {
                return JobStatus.BLOCKED_GLOSSARY_REVIEW;
            }
        }
        return JobStatus.SUCCEEDED;
    }

    private static void killTree(Process process) {
        List<ProcessHandle> handles = new ArrayList<>(process.descendants().toList());
        handles.add(process.toHandle());

        handles.forEach(ProcessHandle::destroy);
        try {
            process.waitFor(KILL_GRACE_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        handles.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
        try {
            process.waitFor(KILL_GRACE_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}