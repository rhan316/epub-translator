package org.dar316.contract;


import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

final class LogTail {

    private static final int MAX_TAIL_BYTES = 64 * 1024;

    private LogTail() {
    }

    static boolean contains(Path logFile, String needle) {
        return readTail(logFile).contains(needle);
    }

    static Optional<String> lastErrorLine(Path logFile) {
        String lastError = null;
        String lastLine = null;
        for (String line : readTail(logFile).split("\\R")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            lastLine = trimmed;
            if (trimmed.contains("| ERROR")) {
                lastError = trimmed;
            }
        }
        return Optional.ofNullable(lastError != null ? lastError : lastLine);
    }

    private static String readTail(Path logFile) {
        try {
            if (!Files.isRegularFile(logFile)) {
                return "";
            }
            byte[] content = Files.readAllBytes(logFile);
            int from = Math.max(0, content.length - MAX_TAIL_BYTES);
            return new String(content, from, content.length - from, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
