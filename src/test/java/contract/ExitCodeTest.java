package contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.dar316.contract.ExitCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ExitCodeTest {

    @ParameterizedTest
    @CsvSource({
            "0, SUCCESS",
            "1, ERROR",
            "130, INTERRUPTED",
            "143, TERMINATED",
            "2, UNKNOWN",
            "137, UNKNOWN",
            "-1, UNKNOWN"
    })
    void mapsProcessExitCodeToSemanticValue(int raw, ExitCode expected) {
        assertEquals(expected, ExitCode.fromProcessExit(raw));
    }

    @Test
    void onlyZeroIsSuccess() {
        assertTrue(ExitCode.SUCCESS.ok());
        assertFalse(ExitCode.ERROR.ok());
        assertFalse(ExitCode.INTERRUPTED.ok());
        assertFalse(ExitCode.TERMINATED.ok());
        assertFalse(ExitCode.UNKNOWN.ok());
    }
}