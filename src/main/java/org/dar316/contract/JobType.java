package org.dar316.contract;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Job type = exactly one script action (1. 3568-3574).
 *
 * <p>Dwa typy łączą akcję główną z {@code --generate-glossary}, bo skrypt dopuszcza to wyłącznie
 * dla {@code --prepare} i {@code --all} (l. 3570–3572)
 */
public enum JobType {
    INSPECT("Project report", "--inspect"),

    VALIDATE_EPUB("Validates the input EPUB (epub-utils)", "--validate-epub"),

    PREPARE("Scans the EPUB and builds project.sqlite3", "--prepare"),

    PREPARE_WITH_GLOSSARY("Scans the EPUB and generates a glossary draft", "--prepare", "--generate-glossary"),

    GENERATE_GLOSSARY("Generates a glossary draft for an existing project", "--generate-glossary"),

    RESCAN_BLOCKS("Rescans project blocks", "--rescan-blocks"),

    TRANSLATE("Translates blocks with pending status", "--translate"),

    VERIFY_GLOSSARY("Generates a report on translation consistency with the glossary", "--verify-glossary"),

    BUILD("Builds the final EPUB", "--build"),

    FULL_PIPELINE("prepare → translate → build (--all)", "--all"),

    FULL_WITH_GLOSSARY("prepare + glossary → translate → build", "--all", "--generate-glossary");

    private final String description;
    private final List<String> cliFlags;

    JobType(String description, String... cliFlags) {
        this.description = description;
        this.cliFlags = List.of(cliFlags);
    }

    public String getDescription() {
        return description;
    }
    public List<String> getCliFlags() {
        return cliFlags;
    }

    public List<String> cliFlags() {
        return cliFlags;
    }

    public boolean primaryAction() {
        return cliFlags.stream()
                .anyMatch(TranslatorContracts.PRIMARY_ACTION_FLAGS::contains);
    }

    public boolean generatesGlossary() {
        return cliFlags.contains(TranslatorContracts.FLAG_GENERATE_GLOSSARY);
    }

    public Optional<String> primaryActionFlag() {
        return cliFlags.stream()
                .filter(TranslatorContracts.PRIMARY_ACTION_FLAGS::contains)
                .findFirst();
    }

    public boolean acceptedByScriptActionRules() {
        return TranslatorContracts.isAcceptedActionCombination(cliFlags);
    }
}
