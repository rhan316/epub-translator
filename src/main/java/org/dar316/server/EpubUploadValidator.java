package org.dar316.server;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class EpubUploadValidator {

    private static final long MAX_UNPACKED_BYTES = 500L * 1024 * 1024;
    private static final int MAX_ENTRIES = 10_000;

    // Osobny limit, ponieważ container.xml odczytujemy do pamięci.
    private static final int MAX_CONTAINER_BYTES = 1024 * 1024;

    private static final String MIMETYPE_ENTRY = "mimetype";
    private static final String CONTAINER_ENTRY = "META-INF/container.xml";

    private static final byte[] EXPECTED_MIMETYPE =
            "application/epub+zip".getBytes(StandardCharsets.US_ASCII);

    private static final String CONTAINER_NAMESPACE =
            "urn:oasis:names:tc:opendocument:xmlns:container";

    private static final String OPF_MEDIA_TYPE =
            "application/oebps-package+xml";

    private EpubUploadValidator() {
    }

    static void validate(Path zipFile) {
        int entries = 0;
        long totalBytes = 0;

        Set<String> seenPaths = new HashSet<>();
        Set<String> files = new HashSet<>();

        byte[] mimetype = null;
        byte[] containerXml = null;

        byte[] buffer = new byte[8192];

        try (InputStream in = Files.newInputStream(zipFile);
             ZipInputStream zis = new ZipInputStream(in)) {

            ZipEntry entry;

            while ((entry = zis.getNextEntry()) != null) {
                entries++;

                if (entries > MAX_ENTRIES) {
                    throw new IllegalArgumentException(
                            "Za dużo wpisów w archiwum (limit " + MAX_ENTRIES + ")");
                }

                String path = validateEntryPath(entry.getName(), entry.isDirectory());

                if (!seenPaths.add(path)) {
                    throw new IllegalArgumentException(
                            "Powtórzona ścieżka w archiwum: " + path);
                }

                // Przyjmujemy wymaganie: mimetype jest pierwszym wpisem
                // i nie jest kompresowany.
                if (entries == 1) {
                    if (!MIMETYPE_ENTRY.equals(path) || entry.isDirectory()) {
                        throw new IllegalArgumentException(
                                "Pierwszym wpisem EPUB musi być plik mimetype");
                    }

                    if (entry.getMethod() != ZipEntry.STORED) {
                        throw new IllegalArgumentException(
                                "Plik mimetype nie może być skompresowany");
                    }
                }

                if (!entry.isDirectory()) {
                    files.add(path);
                }

                ByteArrayOutputStream captured = null;
                int captureLimit = 0;

                if (MIMETYPE_ENTRY.equals(path) && !entry.isDirectory()) {
                    captured = new ByteArrayOutputStream();
                    captureLimit = EXPECTED_MIMETYPE.length;
                } else if (CONTAINER_ENTRY.equals(path) && !entry.isDirectory()) {
                    captured = new ByteArrayOutputStream();
                    captureLimit = MAX_CONTAINER_BYTES;
                }

                int read;
                // Czytamy także dane ewentualnych wpisów katalogowych,
                // aby nie ominąć sumarycznego limitu rozpakowanych danych.
                while ((read = zis.read(buffer)) != -1) {
                    totalBytes += read;

                    if (totalBytes > MAX_UNPACKED_BYTES) {
                        throw new IllegalArgumentException(
                                "Przekroczono limit rozpakowanej wielkości (500 MB)");
                    }

                    if (captured != null) {
                        if ((long) captured.size() + read > captureLimit) {
                            throw new IllegalArgumentException(
                                    "Przekroczono limit rozmiaru wpisu: " + path);
                        }

                        captured.write(buffer, 0, read);
                    }
                }

                if (captured != null) {
                    if (MIMETYPE_ENTRY.equals(path)) {
                        mimetype = captured.toByteArray();
                    } else {
                        containerXml = captured.toByteArray();
                    }
                }

                zis.closeEntry();
            }

        } catch (IOException e) {
            throw new IllegalArgumentException(
                    "Nieprawidłowy plik ZIP/EPUB: " + e.getMessage(), e);
        }

        if (entries == 0) {
            throw new IllegalArgumentException("Archiwum ZIP jest puste");
        }

        if (!Arrays.equals(EXPECTED_MIMETYPE, mimetype)) {
            throw new IllegalArgumentException(
                    "Nieprawidłowa zawartość pliku mimetype");
        }

        if (containerXml == null) {
            throw new IllegalArgumentException(
                    "Brak pliku META-INF/container.xml");
        }

        validateContainer(containerXml, files);
    }

    /**
     * Sprawdza nazwę wpisu ZIP i zwraca ją bez końcowego '/'
     * w przypadku katalogu.
     */
    private static String validateEntryPath(String name, boolean directory) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("Pusta ścieżka w archiwum");
        }

        if (name.startsWith("/")
                || name.contains("\\")
                || name.matches("^[A-Za-z]:.*")) {
            throw new IllegalArgumentException(
                    "Niebezpieczna ścieżka w archiwum: " + name);
        }

        for (int i = 0; i < name.length(); i++) {
            if (Character.isISOControl(name.charAt(i))) {
                throw new IllegalArgumentException(
                        "Niedozwolony znak w ścieżce archiwum");
            }
        }

        String path = directory && name.endsWith("/")
                ? name.substring(0, name.length() - 1)
                : name;

        if (path.isEmpty()) {
            throw new IllegalArgumentException("Pusta ścieżka w archiwum");
        }

        for (String component : path.split("/", -1)) {
            if (component.isEmpty()
                    || component.equals(".")
                    || component.equals("..")) {
                throw new IllegalArgumentException(
                        "Niebezpieczna ścieżka w archiwum: " + name);
            }
        }

        return path;
    }

    private static void validateContainer(
            byte[] containerXml,
            Set<String> archiveFiles) {

        Document document;

        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);

            // Nie pozwalamy dokumentowi pobierać zewnętrznych zasobów
            // ani definiować encji przez DOCTYPE.
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature(
                    "http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(
                    "http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature(
                    "http://xml.org/sax/features/external-parameter-entities", false);

            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");

            document = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(containerXml));

        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new IllegalArgumentException(
                    "Nieprawidłowy lub niedozwolony container.xml", e);
        }

        Element root = document.getDocumentElement();

        if (!isElement(root, "container")) {
            throw new IllegalArgumentException(
                    "Nieprawidłowy element główny container.xml");
        }

        int rootfileCount = 0;

        for (Node child = root.getFirstChild();
             child != null;
             child = child.getNextSibling()) {

            if (!(child instanceof Element rootfiles)
                    || !isElement(rootfiles, "rootfiles")) {
                continue;
            }

            for (Node item = rootfiles.getFirstChild();
                 item != null;
                 item = item.getNextSibling()) {

                if (!(item instanceof Element rootfile)
                        || !isElement(rootfile, "rootfile")) {
                    continue;
                }

                rootfileCount++;

                String mediaType = rootfile.getAttribute("media-type");
                if (!OPF_MEDIA_TYPE.equals(mediaType)) {
                    throw new IllegalArgumentException(
                            "Nieprawidłowy media-type pliku OPF");
                }

                String fullPath = rootfile.getAttribute("full-path");

                /*
                 * Świadome uproszczenie: nie interpretujemy zakodowanych
                 * URI ani fragmentów/query. Odrzucamy je zamiast ryzykować
                 * niejednoznaczną interpretację ścieżki.
                 */
                if (fullPath.contains("%")
                        || fullPath.contains("?")
                        || fullPath.contains("#")) {
                    throw new IllegalArgumentException(
                            "Nieobsługiwany format ścieżki OPF");
                }

                String opfPath = validateEntryPath(fullPath, false);

                if (!archiveFiles.contains(opfPath)) {
                    throw new IllegalArgumentException(
                            "Brak pliku OPF wskazanego w container.xml: "
                                    + opfPath);
                }
            }
        }

        if (rootfileCount == 0) {
            throw new IllegalArgumentException(
                    "container.xml nie wskazuje pliku OPF");
        }
    }

    private static boolean isElement(Element element, String localName) {
        return CONTAINER_NAMESPACE.equals(element.getNamespaceURI())
                && localName.equals(element.getLocalName());
    }
}