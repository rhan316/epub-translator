package contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.dar316.contract.JobType;
import org.dar316.contract.TranslatorContracts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Contract tests that do not run Python: the job type model must match the rules of the script's
 * {@code main()} (l. 3568–3576).
 */
class JobTypeContractTest {

    @Test
    void everyJobTypeProducesAFlagCombinationAcceptedByScript() {
        for (JobType type : JobType.values()) {
            assertTrue(type.acceptedByScriptActionRules(),
                    "JobType " + type + " " + type.cliFlags() + " is rejected by main() (l. 3568–3574)");
        }
    }

    @Test
    void onlyStandaloneGlossaryJobHasNoPrimaryActionFlag() {
        List<JobType> withoutPrimary = Arrays.stream(JobType.values())
                .filter(type -> type.primaryActionFlag().isEmpty())
                .toList();

        assertEquals(List.of(JobType.GENERATE_GLOSSARY), withoutPrimary,
                "Tylko samodzielny glosariusz nie ma akcji głównej (skrypt l. 3610–3611)");
        assertTrue(JobType.GENERATE_GLOSSARY.generatesGlossary());
        assertFalse(JobType.GENERATE_GLOSSARY.primaryAction());
    }

    @ParameterizedTest(name = "{0} -> accepted={1}")
    @MethodSource("actionCombinations")
    void actionCombinationRuleMirrorsScriptMain(List<String> flags, boolean expected) {
        assertEquals(expected, TranslatorContracts.isAcceptedActionCombination(flags));
    }

    static Stream<Arguments> actionCombinations() {
        return Stream.of(
                // accepted by main()
                Arguments.of(List.of("--prepare"), true),
                Arguments.of(List.of("--translate"), true),
                Arguments.of(List.of("--all"), true),
                Arguments.of(List.of("--validate-epub"), true),
                Arguments.of(List.of("--generate-glossary"), true),
                Arguments.of(List.of("--prepare", "--generate-glossary"), true),
                Arguments.of(List.of("--all", "--generate-glossary"), true),
                // rejected by main()
                Arguments.of(List.of(), false),
                Arguments.of(List.of("--prepare", "--translate"), false),
                Arguments.of(List.of("--generate-glossary", "--translate"), false),
                Arguments.of(List.of("--generate-glossary", "--build"), false),
                Arguments.of(List.of("--prepare", "--translate", "--generate-glossary"), false));
    }

    @Test
    void everyFlagUsedByJobTypeIsKnownToTheScript() {

        Set<String> missing = Arrays.stream(JobType.values())
                .flatMap(type -> type.cliFlags().stream()).distinct().sorted().collect(Collectors.toCollection(TreeSet::new));
        missing.removeAll(TranslatorContracts.KNOWN_SCRIPT_FLAGS);

        assertTrue(missing.isEmpty(),
                "Flags used by JobType but missing from KNOWN_SCRIPT_FLAGS: " + missing);
    }

    @Test
    void jobTypesHaveDistinctFlagSets() {
        Set<List<String>> seen = new HashSet<>();
        for (JobType type : JobType.values()) {
            assertTrue(seen.add(type.cliFlags()), "Duplicate flag set: " + type);
        }
    }

    @Test
    void glossaryIsOnlyCombinedWithPrepareOrAllOrStandalone() {
        for (JobType type : JobType.values()) {
            if (!type.generatesGlossary()) {
                continue;
            }
            List<String> companions = type.cliFlags().stream()
                    .filter(flag -> !flag.equals(TranslatorContracts.FLAG_GENERATE_GLOSSARY))
                    .toList();
            boolean allowed = companions.isEmpty()
                    || companions.stream().anyMatch(TranslatorContracts.GLOSSARY_COMPANION_FLAGS::contains);
            assertTrue(allowed, "JobType " + type + " combines --generate-glossary with a disallowed action: " + companions);
        }
    }

    @Test
    void primaryActionTypesCoverAllEightPrimaryFlags() {
        Set<String> fromEnum = Arrays.stream(JobType.values())
                .flatMap(type -> type.cliFlags().stream())
                .filter(TranslatorContracts.PRIMARY_ACTION_FLAGS::contains)
                .collect(Collectors.toSet());

        assertEquals(8, TranslatorContracts.PRIMARY_ACTION_FLAGS.size(),
                "The script has eight primary actions (l. 3568)");
        assertEquals(TranslatorContracts.PRIMARY_ACTION_FLAGS, fromEnum);
    }
}