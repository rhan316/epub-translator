package org.dar316.contract;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

public record JobResult(
        String jobId,
        JobStatus status,
        int exitCode,
        Duration duration,
        String lastErrorLine,
        Path logFile,
        Optional<ProjectState> projectState) {

    public JobResult {
        Objects.requireNonNull(projectState, "projectState must not be null");
    }

    public boolean successful() {
        return status.successful();
    }
}
