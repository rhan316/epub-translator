package org.dar316.contract;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public record TranslatorCommand(
        JobType type,
        Path epub,
        Path projectDir,
        List<Option> options,
        List<String> extraArgs
) {

    public enum Option {
        RESUME(TranslatorContracts.FLAG_RESUME),
        RETRANSLATE(TranslatorContracts.FLAG_RETRANSLATE),
        ALLOW_PARTIAL("--allow-partial"),
        NO_EPUB_UTILS_VALIDATION("--no-epub-utils-validation"),
        NO_JSON_REPAIR("--no-json-repair"),
        NO_LLM_XML_REPAIR("--no-llm-xml-repair"),
        NO_XML_REPAIR_MODEL("--no-xml-repair-model"),
        VERBOSE("--verbose");

        private final String flag;

        Option(String flag) {
            this.flag = flag;
        }

        public String flag() {
            return flag;
        }
    }

    public TranslatorCommand {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(epub, "epub");
        Objects.requireNonNull(projectDir, "projectDir");
        options = List.copyOf(Objects.requireNonNull(options, "options"));
        extraArgs = List.copyOf(Objects.requireNonNull(extraArgs, "extraArgs"));

        if (!projectDir.isAbsolute()) {
            throw new IllegalArgumentException("Katalog projektu musi być ścieżką absolutną: " + projectDir);
        }
        if (epub.getFileName() == null) {
            throw new IllegalArgumentException("EPUB musi wskazywać plik: " + epub);
        }
        if (options.size() != options.stream().distinct().count()) {
            throw new IllegalArgumentException("Powtórzony przełącznik w: " + options);
        }

        boolean resume = options.contains(Option.RESUME);
        boolean retranslate = options.contains(Option.RETRANSLATE);
        boolean translating = type == JobType.TRANSLATE || type == JobType.FULL_PIPELINE;

        if (resume && retranslate) {
            throw new IllegalArgumentException("--resume i --retranslate wykluczają się (l. 3575–3576)");
        }
        if ((resume || retranslate) && !translating) {
            throw new IllegalArgumentException(
                    "--resume/--retranslate mają znaczenie tylko dla --translate i --all: " + type);
        }
        if (translating && !resume && !retranslate) {
            throw new IllegalArgumentException(
                    "Dla " + type + " wymagany jest jawny wybór: --resume albo --retranslate "
                            + "(bez nich skrypt kończy się błędem, gdy wyniki istnieją — l. 2585–2590)");
        }
        if (options.contains(Option.ALLOW_PARTIAL) && type != JobType.BUILD && type != JobType.FULL_PIPELINE) {
            throw new IllegalArgumentException(
                    "--allow-partial ma znaczenie tylko dla --build i --all (l. 3605, 3618): " + type);
        }

        validateExtraArgs(extraArgs, options);
    }

    /** Konstruktor zachowujący dotychczasowe wywołania — bez extraArgs. */
    public TranslatorCommand(JobType type, Path epub, Path projectDir, List<Option> options) {
        this(type, epub, projectDir, options, List.of());
    }

    public List<String> scriptArgs() {
        List<String> args = new ArrayList<>();
        args.add(epub.toString());
        args.add(TranslatorContracts.FLAG_PROJECT_DIR);
        args.add(projectDir.toString());
        args.addAll(type.cliFlags());

        for (Option option : options) {
            args.add(option.flag());
        }
        args.addAll(extraArgs);

        return List.copyOf(args);
    }

    public List<String> toArgv(Path pythonExecutable, Path script) {
        Objects.requireNonNull(pythonExecutable, "pythonExecutable");
        Objects.requireNonNull(script, "script");

        List<String> argv = new ArrayList<>();
        argv.add(pythonExecutable.toString());
        argv.add("-u");
        argv.add(script.toString());
        argv.addAll(scriptArgs());

        return List.copyOf(argv);
    }

    private static void validateExtraArgs(List<String> extraArgs, List<Option> options) {
        Set<String> ownedByContract = new HashSet<>(TranslatorContracts.PRIMARY_ACTION_FLAGS);
        ownedByContract.add(TranslatorContracts.FLAG_PROJECT_DIR);
        ownedByContract.add(TranslatorContracts.FLAG_GENERATE_GLOSSARY);
        ownedByContract.add(TranslatorContracts.FLAG_RESUME);
        ownedByContract.add(TranslatorContracts.FLAG_RETRANSLATE);

        Set<String> optionFlags = options.stream().map(Option::flag).collect(Collectors.toSet());
        Set<String> seenFlags = new HashSet<>();

        for (String arg : extraArgs) {
            if (arg == null || arg.isBlank()) {
                throw new IllegalArgumentException("extraArgs nie może zawierać pustych ani null argumentów");
            }
            if (!arg.startsWith("-")) {
                continue; // wartość poprzedniego przełącznika
            }
            if (arg.matches("-\\d+(\\.\\d+)?")) {
                continue; // liczba ujemna jako wartość, np. -1
            }
            if (!TranslatorContracts.KNOWN_SCRIPT_FLAGS.contains(arg)) {
                throw new IllegalArgumentException("Nieznany lub błędny format przełącznika w extraArgs: " + arg);
            }
            if (ownedByContract.contains(arg)) {
                throw new IllegalArgumentException(
                        "Przełącznik " + arg + " jest zarządzany przez type/options/--project-dir, nie przez extraArgs");
            }
            if (optionFlags.contains(arg)) {
                throw new IllegalArgumentException("Przełącznik " + arg + " został już podany przez Option");
            }
            if (!seenFlags.add(arg)) {
                throw new IllegalArgumentException("Powtórzony przełącznik w extraArgs: " + arg);
            }
        }
    }
}