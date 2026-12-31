package org.dar316.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

@Component
public class JobStore {

    private static final Logger log =  LoggerFactory.getLogger(JobStore.class);
    private final Path dir;
    private final ObjectMapper objectMapper;

    public JobStore(
            @Value("${app.data-dir}") String dataDir,
            ObjectMapper objectMapper
    ) {
        this.dir = Paths.get(dataDir).toAbsolutePath().normalize().resolve("jobs");
        this.objectMapper = objectMapper;
        try {
            Files.createDirectories(this.dir);
        } catch (IOException e) {
            throw new IllegalStateException("I can't create a task directory: " +  this.dir, e);
        }
    }

    @PostConstruct
    void recoveryAfterRestart() {
        for (JobRecord record : list()) {
            if ("RUNNING".equals(record.status())) {
                save(new JobRecord(
                        record.jobId(), record.type(), "INTERRUPTED", record.projectDir(),
                        record.uploadPath(), record.outputPath(), record.exitCode(),
                        "The server has rebooted during the task — you can resume with --resume",
                        record.createdAt(), Instant.now()));
                log.info("Task {} marked INTERRUPTED after server restart", record.jobId());
            }
        }
    }

    public synchronized void save(JobRecord record) {
        Path target = dir.resolve(record.jobId() + ".json");
        Path tmp = dir.resolve(record.jobId() + ".json.tmp");
        try {
            objectMapper.writeValue(tmp.toFile(), record);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("I can't move job record to: " + target, e);
        }
    }

    public Optional<JobRecord> get(String jobId) {
        Path file = dir.resolve(jobId + ".json");
        if (!file.getFileName()
                        .toString()
                        .equals(jobId +  ".json") ||
                        !Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(file.toFile(), JobRecord.class));
        } catch (IOException e) {
            log.error("Error reading file: " +  file, e);
            return Optional.empty();
        }
    }

    public List<JobRecord> list() {
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.filter(p -> p.getFileName()
                            .toString()
                            .endsWith(".json"))
                    .map(p -> get(p.getFileName()
                            .toString()
                            .substring(0, p.getFileName().toString().length() - 5)))
                    .flatMap(Optional::stream)
                    .sorted(Comparator.comparing(JobRecord::createdAt))
                    .toList();
        } catch (Exception e) {
            return List.of();
        }
    }
}
