package org.dar316.contract;

import java.util.Collection;
import java.util.Set;

public final class TranslatorContracts {

    public static final String SCRIPT_NAME = "tech_book_epub_translator_v5.py";
    public static final String SCRIPT_VERSION = "0.4.0";
    public static final String ENV_API_KEY = "OPENROUTER_API_KEY";
    public static final String FLAG_PROJECT_DIR = "--project-dir";
    public static final String FLAG_GENERATE_GLOSSARY = "--generate-glossary";
    public static final Set<String> GLOSSARY_COMPANION_FLAGS = Set.of("--prepare", "--all");
    public static final String FLAG_RESUME = "--resume";
    public static final String FLAG_RETRANSLATE = "--retranslate";
    public static final String SIGNATURE_EXISTING_RESULTS = "Wyniki istnieją; użyj --resume albo --retranslate";
    public static final String SIGNATURE_GLOSSARY_DRAFT_PENDING = "Szkic wymaga zatwierdzenia";
    public static final String SIGNATURE_MISSING_API_KEY = "Brak OPENROUTER_API_KEY";

    public static final Set<String> PRIMARY_ACTION_FLAGS = Set.of(
            "--prepare",
            "--rescan-blocks",
            "--translate",
            "--build",
            "--inspect",
            "--verify-glossary",
            "--validate-epub",
            "--all"
    );

    public static final Set<String> KNOWN_SCRIPT_FLAGS = Set.of(
            "--all",
            "--allow-partial",
            "--batch-chars",
            "--build",
            "--force",
            "--front-matter-until",
            "--generate-glossary",
            "--glossary",
            "--glossary-batch-chars",
            "--glossary-force",
            "--glossary-max-candidates",
            "--glossary-max-tokens",
            "--glossary-model",
            "--glossary-output",
            "--glossary-reasoning-effort",
            "--glossary-request-delay",
            "--glossary-temperature",
            "--inspect",
            "--max-blocks-per-batch",
            "--max-context-chars",
            "--max-retry-tokens",
            "--max-tokens",
            "--model",
            "--no-epub-utils-validation",
            "--no-json-repair",
            "--no-llm-xml-repair",
            "--no-skip-front-matter",
            "--no-translate-alt",
            "--no-xml-repair-model",
            "--output",
            "--prepare",
            "--project-dir",
            "--reasoning-effort",
            "--report-csv",
            "--request-delay",
            "--rescan",
            "--rescan-blocks",
            "--resume",
            "--retranslate",
            "--single-block-attempts",
            "--target-language",
            "--temperature",
            "--translate",
            "--validate-epub",
            "--verbose",
            "--verify-glossary",
            "--version",
            "--xml-repair-model",
            "--xml-repair-model-attempts",
            "-v");

    public static boolean isAcceptedActionCombination(Collection<String> flags) {
        long primaryCount = flags.stream().filter(PRIMARY_ACTION_FLAGS::contains).count();
        boolean glossaryRequested = flags.contains(FLAG_GENERATE_GLOSSARY);

        if (glossaryRequested) {
            return primaryCount == 0 ||
                    (primaryCount == 1 && flags.stream().anyMatch(GLOSSARY_COMPANION_FLAGS::contains));
        }

        return primaryCount == 1;
    }

    private TranslatorContracts(){}
}
