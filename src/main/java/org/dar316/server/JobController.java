package org.dar316.server;

import org.dar316.contract.JobType;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/jobs")
public class JobController {
    private final JobService service;

    public JobController(JobService service) {
        this.service = service;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<JobRecord> submit(
            @RequestParam("file")MultipartFile file,
            @RequestParam("type") JobType type,
            @RequestParam(value = "options", required = false) List<String> options,
            @RequestParam(value = "extraArgs",  required = false) List<String> extraArgs) {
        var record = service.submit(file, type, options, extraArgs);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(record);
    }

    @GetMapping
    public List<JobRecord> list() {
        return service.list();
    }
    @GetMapping("/{jobId}")
    public JobRecord get(@PathVariable("jobId") String jobId) {
        return service.get(jobId);
    }

    @PostMapping("/{jobId}/cancel")
    public ResponseEntity<JobRecord> cancel(@PathVariable("jobId") String jobId) {
        return ResponseEntity.accepted().body(service.cancel(jobId));
    }

    @GetMapping("/{jobId}/download")
    public ResponseEntity<Resource> download(@PathVariable("jobId") String jobId) {
        var resource = service.download(jobId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=" + resource.getFilename())
                .contentType(MediaType.parseMediaType("application/epub+zip"))
                .body(resource);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("error", String.valueOf(e.getMessage())));
    }
}
