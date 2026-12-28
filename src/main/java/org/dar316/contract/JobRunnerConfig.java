package org.dar316.contract;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record JobRunnerConfig(
        Path pythonExecutable,
        Path scriptPath,
        Map<String, String> environment,
        Duration defaultTimeout) {

    public static final List<String> ALLOWED_PARENT_VARIABLES =
            List.of("PATH", "HOME", "LANG", "LC_ALL", "TZ", "TMPDIR");

    public JobRunnerConfig {
        Objects.requireNonNull(pythonExecutable, "pythonExecutable");
        Objects.requireNonNull(scriptPath, "scriptPath");
        environment = Map.copyOf(Objects.requireNonNull(environment, "environment"));
        Objects.requireNonNull(defaultTimeout, "defaultTimeout");
    }

    public static Map<String, String> allowlistEnvironment(Map<String, String> parent) {
        Map<String, String> allowed = new LinkedHashMap<>();
        for (String name : ALLOWED_PARENT_VARIABLES) {
            String value = parent.get(name);
            if (value != null && !value.isBlank()) {
                allowed.put(name, value);
            }
        }
        allowed.put("PYTHONIOENCODING", "UTF-8");
        allowed.put("PYTHONUTF8", "1");
        return Map.copyOf(allowed);
    }
}
