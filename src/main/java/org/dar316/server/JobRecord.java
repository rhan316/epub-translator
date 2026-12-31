// JobRecord.java — trwały rekord zadania zapisywany jako JSON
package org.dar316.server;

import java.time.Instant;

public record JobRecord(
        String jobId,
        String type,
        String status,
        String projectDir,
        String uploadPath,
        String outputPath,
        Long exitCode,
        String lastErrorLine,
        Instant createdAt,
        Instant finishedAt) {
}
