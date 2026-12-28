package org.dar316.contract;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.dar316.contract.TranslatorCommand.Option;

public record JobRequest(
        JobType type,
        Path epub,
        Path projectDir,
        List<Option> options,
        Map<String, String> environment,
        Duration timeout) {

    public JobRequest {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(epub, "epub");
        Objects.requireNonNull(projectDir, "projectDir");
        options = List.copyOf(Objects.requireNonNull(options, "options"));
        environment = Map.copyOf(Objects.requireNonNull(environment, "environment"));
        if (timeout != null && (timeout.isNegative() || timeout.isZero())) {
            throw new IllegalArgumentException("timeout musi być dodatni");
        }
    }

    public static JobRequest of(JobType type, Path epub, Path projectDir, Option... options) {
        return new JobRequest(type, epub, projectDir, List.of(options), Map.of(), null);
    }

    public JobRequest withEnvironment(Map<String, String> overrides) {
        return new JobRequest(type, epub, projectDir, options, overrides, timeout);
    }

    public JobRequest withTimeout(Duration value) {
        return new JobRequest(type, epub, projectDir, options, environment, value);
    }
}
