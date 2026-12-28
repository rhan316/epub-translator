package contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import org.dar316.contract.JobType;
import org.dar316.contract.TranslatorCommand;
import org.dar316.contract.TranslatorCommand.Option;
import org.junit.jupiter.api.Test;

class TranslatorCommandExtraArgsTest {

    private static final Path EPUB = Path.of("/tmp/book.epub");
    private static final Path PROJECT = Path.of("/tmp/proj");

    private static TranslatorCommand cmd(List<Option> options, String... extra) {
        return new TranslatorCommand(JobType.TRANSLATE, EPUB, PROJECT, options, List.of(extra));
    }

    @Test
    void appendsExtraArgsAtTheEndOfScriptArgs() {
        TranslatorCommand command = cmd(List.of(Option.RESUME, Option.NO_JSON_REPAIR),
                "--request-delay", "0", "--model", "openai/test");

        List<String> args = command.scriptArgs();
        assertEquals(List.of("--request-delay", "0", "--model", "openai/test"),
                args.subList(args.size() - 4, args.size()));
        assertEquals(4, command.extraArgs().size());
    }

    @Test
    void fourArgumentConstructorStillWorksAndHasEmptyExtraArgs() {
        TranslatorCommand command = new TranslatorCommand(JobType.PREPARE, EPUB, PROJECT, List.of());
        assertTrue(command.extraArgs().isEmpty());
        assertTrue(command.scriptArgs().contains("--prepare"));
    }

    @Test
    void rejectsFlagsOwnedByContract() {
        assertThrows(IllegalArgumentException.class, () -> cmd(List.of(Option.RESUME), "--project-dir", "/tmp/inne"));
        assertThrows(IllegalArgumentException.class, () -> cmd(List.of(Option.RESUME), "--prepare"));
        assertThrows(IllegalArgumentException.class, () -> cmd(List.of(Option.RESUME), "--generate-glossary"));
        assertThrows(IllegalArgumentException.class, () -> cmd(List.of(Option.RESUME), "--retranslate"));
    }

    @Test
    void rejectsFlagsAlreadyPassedViaOptionEnum() {
        assertThrows(IllegalArgumentException.class,
                () -> cmd(List.of(Option.RESUME, Option.NO_JSON_REPAIR), "--no-json-repair"));
    }

    @Test
    void rejectsDuplicateOptionFlagEvenWithDifferentValue() {
        assertThrows(IllegalArgumentException.class,
                () -> cmd(List.of(Option.RESUME), "--request-delay", "0", "--request-delay", "1"));
    }

    @Test
    void rejectsUnknownEqualsSyntaxAndBlankTokens() {
        assertThrows(IllegalArgumentException.class, () -> cmd(List.of(Option.RESUME), "--request-delay=0"));
        assertThrows(IllegalArgumentException.class, () -> cmd(List.of(Option.RESUME), "--not-a-real-flag", "1"));
        assertThrows(IllegalArgumentException.class, () -> cmd(List.of(Option.RESUME), "  "));
    }

    @Test
    void allowsNegativeNumericValueAsFlagArgument() {
        assertEquals("-0.5", cmd(List.of(Option.RESUME), "--temperature", "-0.5").extraArgs().get(1));
    }

    @Test
    void returnsDefensiveCopyOfExtraArgs() {
        List<String> mutable = new java.util.ArrayList<>(List.of("--request-delay", "0"));
        TranslatorCommand command = cmd(List.of(Option.RESUME), "--request-delay", "0");
        mutable.add("późno");
        assertEquals(List.of("--request-delay", "0"), command.extraArgs());
    }
}