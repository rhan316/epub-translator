package contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.dar316.contract.JobType;
import org.dar316.contract.TranslatorCommand;
import org.dar316.contract.TranslatorContracts;
import org.junit.jupiter.api.Test;

class TranslatorCommandTest {

    private static final Path PROJECT = Path.of("/projects/ksiazka");
    private static final Path EPUB = PROJECT.resolve("source.epub");
    private static final Path PYTHON = Path.of("/app/venv/bin/python");
    private static final Path SCRIPT = Path.of("/app/translator/tech_book_epub_translator_v5.py");

    /** Buduje komendę z przełącznikiem wymaganym przez regułę jawności dla zadań tłumaczących. */
    private static TranslatorCommand command(JobType type, TranslatorCommand.Option... extra) {
        List<TranslatorCommand.Option> options = new ArrayList<>(List.of(extra));
        boolean translating = type == JobType.TRANSLATE || type == JobType.FULL_PIPELINE;
        if (translating && !options.contains(TranslatorCommand.Option.RESUME)
                && !options.contains(TranslatorCommand.Option.RETRANSLATE)) {
            options.add(TranslatorCommand.Option.RESUME);
        }
        return new TranslatorCommand(type, EPUB, PROJECT, options);
    }

    @Test
    void argvStartsWithUnbufferedInterpreterAndScript() {
        List<String> argv = command(JobType.PREPARE).toArgv(PYTHON, SCRIPT);

        assertEquals(List.of(PYTHON.toString(), "-u", SCRIPT.toString()), argv.subList(0, 3));
    }

    @Test
    void scriptArgsAlwaysCarryExplicitProjectDir() {
        for (JobType type : JobType.values()) {
            List<String> args = command(type).scriptArgs();

            assertEquals(EPUB.toString(), args.get(0), type + ": EPUB musi być pierwszym argumentem");
            int index = args.indexOf(TranslatorContracts.FLAG_PROJECT_DIR);
            assertTrue(index >= 0, type + ": brak --project-dir");
            assertEquals(PROJECT.toString(), args.get(index + 1), type + ": --project-dir bez ścieżki katalogu");
        }
    }

    @Test
    void scriptArgsAlwaysFormAnActionCombinationAcceptedByScript() {
        for (JobType type : JobType.values()) {
            List<String> args = command(type).scriptArgs();

            long primaries = args.stream()
                    .filter(TranslatorContracts.PRIMARY_ACTION_FLAGS::contains)
                    .count();

            assertTrue(primaries <= 1, type + ": najwyżej jedna akcja główna (l. 3568–3574)");
            assertTrue(TranslatorContracts.isAcceptedActionCombination(args),
                    type + ": " + args + " — kombinacja odrzucona przez main() (l. 3568–3574)");
        }
    }

    @Test
    void standaloneGlossaryJobCarriesNoPrimaryActionFlag() {
        List<String> args = command(JobType.GENERATE_GLOSSARY).scriptArgs();

        assertTrue(args.contains(TranslatorContracts.FLAG_GENERATE_GLOSSARY));
        assertEquals(0, args.stream().filter(TranslatorContracts.PRIMARY_ACTION_FLAGS::contains).count(),
                "GENERATE_GLOSSARY nie ma akcji głównej (skrypt l. 3570–3572)");
        assertTrue(TranslatorContracts.isAcceptedActionCombination(args));
    }

    @Test
    void prepareWithGlossaryEmitsBothFlags() {
        List<String> args = command(JobType.PREPARE_WITH_GLOSSARY).scriptArgs();

        assertTrue(args.contains("--prepare"));
        assertTrue(args.contains(TranslatorContracts.FLAG_GENERATE_GLOSSARY));
    }

    @Test
    void everyOptionFlagIsKnownToTheScript() {
        for (TranslatorCommand.Option option : TranslatorCommand.Option.values()) {
            assertTrue(TranslatorContracts.KNOWN_SCRIPT_FLAGS.contains(option.flag()),
                    "Przełącznik spoza inwentaryzacji skryptu: " + option.flag());
        }
    }

    @Test
    void resumeAndRetranslateAreMutuallyExclusive() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () ->
                new TranslatorCommand(JobType.TRANSLATE, EPUB, PROJECT,
                        List.of(TranslatorCommand.Option.RESUME, TranslatorCommand.Option.RETRANSLATE)));

        assertTrue(exception.getMessage().contains("wykluczają"));
    }

    @Test
    void translateRequiresExplicitResumeOrRetranslate() {
        for (JobType type : List.of(JobType.TRANSLATE, JobType.FULL_PIPELINE)) {
            IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                    () -> new TranslatorCommand(type, EPUB, PROJECT, List.of()),
                    type + ": brak wyboru między --resume a --retranslate musi być błędem");

            assertTrue(exception.getMessage().contains("--resume"));
        }
    }

    @Test
    void allowPartialIsAcceptedOnlyForBuildAndFullPipeline() {
        assertTrue(command(JobType.BUILD, TranslatorCommand.Option.ALLOW_PARTIAL)
                .scriptArgs().contains("--allow-partial"));

        assertThrows(IllegalArgumentException.class, () ->
                new TranslatorCommand(JobType.PREPARE, EPUB, PROJECT,
                        List.of(TranslatorCommand.Option.ALLOW_PARTIAL)));
    }

    @Test
    void resumeIsRejectedForNonTranslatingActions() {
        assertThrows(IllegalArgumentException.class, () ->
                new TranslatorCommand(JobType.PREPARE, EPUB, PROJECT,
                        List.of(TranslatorCommand.Option.RESUME)));
    }

    @Test
    void projectDirMustBeAbsolute() {
        assertThrows(IllegalArgumentException.class, () ->
                new TranslatorCommand(JobType.PREPARE, Path.of("source.epub"), Path.of("wzgledny/katalog"), List.of()));
    }

    @Test
    void duplicateOptionsAreRejected() {
        assertThrows(IllegalArgumentException.class, () ->
                new TranslatorCommand(JobType.PREPARE, EPUB, PROJECT,
                        List.of(TranslatorCommand.Option.VERBOSE, TranslatorCommand.Option.VERBOSE)));
    }
}
