package org.dar316.contract;

public enum ExitCode {
    SUCCESS(0, "OK"),

    ERROR(1, "Critical error or translate() returned False"),

    INTERRUPTED(130, "KeyboardInterrupt — interrupted by SIGINT"),

    TERMINATED(143, "SIGTERM — process terminated by ProcessHandle.destroy(); the script has no signal handler"),

    UNKNOWN(-1, "Unrecognized exit code");

    private final int code;
    private final String description;

    ExitCode(int code, String description) {
        this.code = code;
        this.description = description;
    }

    public int code() {
        return code;
    }

    public String description() {
        return description;
    }

    public boolean ok() {
        return this == SUCCESS;
    }

    public static ExitCode fromProcessExit(int rawCode) {
        return switch (rawCode) {
            case 0 -> SUCCESS;
            case 1 -> ERROR;
            case 130 -> INTERRUPTED;
            case 143 -> TERMINATED;
            default -> UNKNOWN;
        };
    }
}
