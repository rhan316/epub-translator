package org.dar316.job;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.dar316.contract.JobType;
import org.dar316.contract.TranslatorCommand.Option;

public record JobRequest(
        JobType type,
        Path epub,
        Path projectDir,
        List<Option> options,
        List<String> extraArgs,
        Map<String, String> environment,
        Duration timeout) {

    public JobRequest {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(epub, "epub");
        Objects.requireNonNull(projectDir, "projectDir");
        options = List.copyOf(Objects.requireNonNull(options, "options"));
        extraArgs = List.copyOf(Objects.requireNonNull(extraArgs, "extraArgs"));
        environment = Map.copyOf(Objects.requireNonNull(environment, "environment"));
        if (timeout != null && (timeout.isNegative() || timeout.isZero())) {
            throw new IllegalArgumentException("timeout musi być dodatni");
        }
    }

    /** Konstruktor zachowujący dotychczasowe 6-argumentowe wywołania. */
    public JobRequest(JobType type, Path epub, Path projectDir, List<Option> options,
                      Map<String, String> environment, Duration timeout) {
        this(type, epub, projectDir, options, List.of(), environment, timeout);
    }

    public static JobRequest of(JobType type, Path epub, Path projectDir, Option... options) {
        return new JobRequest(type, epub, projectDir, List.of(options), List.of(), Map.of(), null);
    }

    public JobRequest withExtraArgs(List<String> value) {
        return new JobRequest(type, epub, projectDir, options, value, environment, timeout);
    }

    public JobRequest withExtraArgs(String... value) {
        return withExtraArgs(List.of(value));
    }

    public JobRequest withEnvironment(Map<String, String> overrides) {
        return new JobRequest(type, epub, projectDir, options, extraArgs, overrides, timeout);
    }

    public JobRequest withTimeout(Duration value) {
        return new JobRequest(type, epub, projectDir, options, extraArgs, environment, value);
    }
}