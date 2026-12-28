package org.dar316.contract;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class JobHandle {

    private static final long AWAIT_SECONDS = 120;

    private final String id;
    private final Process process;
    private final Path logFile;
    private final List<String> argv;
    private final Path workingDirectory;
    private final Instant startedAt;
    private final CompletableFuture<JobResult> future = new CompletableFuture<>();
    private final AtomicBoolean cancelRequested = new AtomicBoolean();

    JobHandle(String id, Process process, Path logFile, List<String> argv, Path workingDirectory, Instant startedAt) {
        this.id = id;
        this.process = process;
        this.logFile = logFile;
        this.argv = List.copyOf(argv);
        this.workingDirectory = workingDirectory;
        this.startedAt = startedAt;
    }

    public String id() {
        return id;
    }

    public long pid() {
        return process.pid();
    }

    public Path logFile() {
        return logFile;
    }

    public List<String> argv() {
        return argv;
    }

    public Path workingDirectory() {
        return workingDirectory;
    }

    public boolean isDone() {
        return future.isDone();
    }

    public void cancel() {
        cancelRequested.set(true);
    }

    public JobResult await() {
        try {
            return future.get(AWAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Przerwano oczekiwanie na zadanie " + id, e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Zadanie " + id + " zakończyło się wyjątkiem", e.getCause());
        } catch (TimeoutException e) {
            throw new IllegalStateException("Zadanie " + id + " nie zakończyło się w " + AWAIT_SECONDS + " s", e);
        }
    }

    Instant startedAt() {
        return startedAt;
    }

    boolean cancelRequested() {
        return cancelRequested.get();
    }

    Process process() {
        return process;
    }

    void complete(JobResult result) {
        future.complete(result);
    }
}