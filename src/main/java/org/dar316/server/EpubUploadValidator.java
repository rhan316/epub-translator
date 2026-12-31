// EpubUploadValidator.java — ochrona przed zip-slip i zip-bombą przed zapisaniem projektu
package org.dar316.server;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class EpubUploadValidator {

    private static final long MAX_UNPACKED_BYTES = 500L * 1024 * 1024;
    private static final int MAX_ENTRIES = 10_000;

    private EpubUploadValidator() {
    }

    static void validate(Path zipFile) {
        int entries = 0;
        long totalBytes = 0;
        byte[] buffer = new byte[8192];

        try (InputStream in = Files.newInputStream(zipFile);
             ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries++;
                if (entries > MAX_ENTRIES) {
                    throw new IllegalArgumentException("Za dużo wpisów w archiwum (limit " + MAX_ENTRIES + ")");
                }
                String name = entry.getName();
                Path normalized = Path.of(name).normalize();
                if (name.startsWith("/") || name.contains("\\") || normalized.startsWith("..")) {
                    throw new IllegalArgumentException("Niebezpieczna ścieżka w archiwum (zip-slip): " + name);
                }
                int read;
                while (!entry.isDirectory() && (read = zis.read(buffer)) != -1) {
                    totalBytes += read;
                    if (totalBytes > MAX_UNPACKED_BYTES) {
                        throw new IllegalArgumentException("Przekroczono limit rozpakowanej wielkości (500 MB)");
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Nieprawidłowy plik ZIP/EPUB: " + e.getMessage(), e);
        }

        if (entries == 0) {
            throw new IllegalArgumentException("Archiwum ZIP jest puste");
        }
    }
}
