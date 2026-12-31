package org.dar316.server;

import org.dar316.contract.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class JobService {

    private final JobRunner runner;
    private final JobStore store;
    private final Path uploadsDir;
    private final Path projectsDir;
    private final Path outputDir;
    private final Map<String, JobHandle> handles =  new ConcurrentHashMap<>();

    public JobService(
            @Value("${app.data-dir}") String dataDir,
            @Value("${app.translator-python}") String python,
            @Value("${app.translator-script}") String script,
            @Value("${app.job-timeout-mintes}") long timeoutMinutes,
            JobStore store
    ) {
        Path base = Path.of(dataDir).toAbsolutePath().normalize();
        this.uploadsDir = base.resolve("upload");
        this.projectsDir = base.resolve("projects");
        this.outputDir = base.resolve("output");
        this.store = store;
        try {
            Files.createDirectories(uploadsDir);
            Files.createDirectories(projectsDir);
            Files.createDirectories(outputDir);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        Map<String, String> env = new LinkedHashMap<>(
                JobRunnerConfig.allowlistEnvironment(System.getenv()));
        String apiKey = System.getenv("OPENROUTER_API_KEY");
        if (apiKey != null && !apiKey.isBlank()) {
            env.put("OPENROUTER_API_KEY", apiKey);
        }
        this.runner = new JobRunner(new JobRunnerConfig(
                Path.of(python), Path.of(script), env, Duration.ofMinutes(timeoutMinutes)
        ));
    }

    public JobRecord submit(
            MultipartFile file,
            JobType type,
            List<String> optionNames,
            List<String> extraArgs
    ) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("file is null or empty");
        }

        String original = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();

        if (!original.toLowerCase(Locale.ROOT).endsWith(".epub")) {
            throw new IllegalArgumentException("only epub files are supported");
        }

        List<TranslatorCommand.Option> options = parseOptions(optionNames);
        String jobId = UUID.randomUUID().toString();
        Path upload = uploadsDir.resolve(jobId + ".epub");
        Path projectDir =  projectsDir.resolve(jobId);
        Path output = outputDir.resolve(jobId + ".epub");

        List<String> finalExtra = new ArrayList<>(extraArgs == null ? List.of() : extraArgs);
        if (type == JobType.BUILD || type == JobType.FULL_PIPELINE) {
            finalExtra.add("--output");
            finalExtra.add(output.toString());
        }

        // Walidacja kontraktu
        new TranslatorCommand(type, upload, projectDir, options, finalExtra);

        try {
            Path temp = Files.createTempFile(uploadsDir, "upload-", ".epub.tmp");
            try {
                file.transferTo(temp);
                EpubUploadValidator.validate(temp);
                Files.move(temp, upload, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temp);
            }

            var request = org.dar316.job.JobRequest.of(
                    type, upload, projectDir, options.toArray(TranslatorCommand.Option[]::new));
            var handle = runner.start(request);
            var running = new JobRecord(
                    jobId, type.name(), "RUNNING", projectDir.toString(),
                    upload.toString(), output.toString(),
                    null, null, Instant.now(), null
            );

            store.save(running);
            handles.put(jobId, handle);

            Thread.ofVirtual().name("job-watcher-" + jobId.substring(0, 8)).start(() -> {
                var result = handle.await();
                var done = new JobRecord(
                        jobId, type.name(), result.status().name(), projectDir.toString(),
                        upload.toString(), output.toString(), (long) result.exitCode(),
                        result.lastErrorLine(), running.createdAt(), Instant.now());
                store.save(done);
                handles.remove(jobId);
            });

            return running;
        } catch (ProjectBusyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Project is busy");
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage());
        }
    }

    public List<JobRecord> list() {
        return store.list();
    }

    public JobRecord get(String jobId) {
        return store.get(jobId).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job not found")
        );
    }

    public JobRecord cancel(String jobId) {
        get(jobId);
        JobHandle handle = handles.get(jobId);
        if (handle == null || handle.isDone()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job not found");
        }

        handle.cancel();
        return get(jobId);
    }

    public Resource download(String jobId) {
        JobRecord record = get(jobId);
        if (!"SUCCEEDED".equals(record.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job not found");
        }

        Path output = Path.of(record.outputPath());

        if (!Files.isRegularFile(output)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Job not found");
        }

        return new FileSystemResource(output);
    }

    private static List<TranslatorCommand.Option> parseOptions(List<String> names) {
        List<TranslatorCommand.Option> result = new ArrayList<>();
        for (String name : names == null ? List.<String>of() : names) {
            try {
                result.add(TranslatorCommand.Option.valueOf(name.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown option: " + name);
            }
        }

        return result;
    }
}
