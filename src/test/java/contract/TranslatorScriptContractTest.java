package contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.dar316.contract.TranslatorContracts;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Test zamrażający kontrakt: czyta źródło skryptu Pythona i porównuje je z {@link TranslatorContracts}.
 *
 * <p>Jeśli skrypt dostanie nową flagę, nowy komunikat błędu albo nową wersję, ten test ma obalić build
 * i wymusić świadomą aktualizację kontraktu — zamiast cichego rozjechania się warstwy Javy i Pythona.
 *
 * <p>Gdy skrypt nie jest dostępny (np. uruchomienie samych testów Javy bez repozytorium),
 * testy klasy są pomijane, a nie wywalane.
 */
class TranslatorScriptContractTest {

    private static String source;

    @BeforeAll
    static void loadScript() throws IOException {
        List<Path> candidates = List.of(
                Path.of(System.getProperty("translator.script", "translator/tech_book_epub_translator_v5.py")),
                Path.of("../translator/tech_book_epub_translator_v5.py"),
                Path.of("translator/tech_book_epub_translator_v5.py"));

        Path script = candidates.stream().filter(Files::isRegularFile).findFirst().orElse(null);
        Assumptions.assumeTrue(script != null,
                "Nie znaleziono " + TranslatorContracts.SCRIPT_NAME + " — test kontraktu pominięty");

        source = Files.readString(script, StandardCharsets.UTF_8);
    }

    @Test
    void scriptVersionMatchesFrozenContract() {
        Matcher matcher = Pattern.compile("APP_VERSION\\s*=\\s*'([^']+)'").matcher(source);

        assertTrue(matcher.find(), "Nie znaleziono APP_VERSION w skrypcie");
        assertEquals(TranslatorContracts.SCRIPT_VERSION, matcher.group(1),
                "Wersja skryptu zmieniona — zaktualizuj TranslatorContracts i przejrzyj kontrakt");
    }

    @Test
    void knownFlagsMatchArgparseInventory() {
        String parserBlock = block("def build_parser()", "return parser");

        Set<String> scriptFlags = Pattern.compile("'(--?[A-Za-z][A-Za-z0-9-]*)'")
                .matcher(parserBlock)
                .results()
                .map(match -> match.group(1))
                .collect(Collectors.toSet());

        assertEquals(TranslatorContracts.KNOWN_SCRIPT_FLAGS, scriptFlags,
                "Inwentaryzacja flag w TranslatorContracts rozjechała się z build_parser()");
    }

    @Test
    void primaryActionFlagsMatchMainDispatchList() {
        Matcher matcher = Pattern.compile("primary\\s*=\\s*\\[(.*?)]").matcher(source);
        assertTrue(matcher.find(), "Nie znaleziono listy primary w main()");

        Set<String> scriptPrimary = Pattern.compile("args\\.([a-z_]+)")
                .matcher(matcher.group(1))
                .results()
                .map(match -> "--" + match.group(1).replace('_', '-'))
                .collect(Collectors.toSet());

        assertEquals(TranslatorContracts.PRIMARY_ACTION_FLAGS, scriptPrimary,
                "Lista akcji głównych w main() rozjechała się z PRIMARY_ACTION_FLAGS");
    }

    @Test
    void failureAndGateSignaturesExistInScript() {
        assertTrue(source.contains(TranslatorContracts.SIGNATURE_EXISTING_RESULTS),
                "Brak podpisu: " + TranslatorContracts.SIGNATURE_EXISTING_RESULTS);
        assertTrue(source.contains(TranslatorContracts.SIGNATURE_GLOSSARY_DRAFT_PENDING),
                "Brak podpisu: " + TranslatorContracts.SIGNATURE_GLOSSARY_DRAFT_PENDING);
        assertTrue(source.contains(TranslatorContracts.SIGNATURE_MISSING_API_KEY),
                "Brak podpisu: " + TranslatorContracts.SIGNATURE_MISSING_API_KEY);
    }

    @Test
    void glossaryCompanionRuleMatchesScriptGuard() {
        String normalized = source.replaceAll("\\s+", " ");

        assertTrue(normalized.contains("count == 1 and (not (args.prepare or args.all))"),
                "Reguła łączenia --generate-glossary z --prepare/--all zmieniła się w skrypcie (l. 3570–3572)");
    }

    private static String block(String startMarker, String endMarker) {
        int start = source.indexOf(startMarker);
        int end = source.indexOf(endMarker, start);

        if (start < 0 || end < 0) {
            fail("Nie znaleziono bloku " + startMarker + " ... " + endMarker);
        }
        return source.substring(start, end);
    }
}
