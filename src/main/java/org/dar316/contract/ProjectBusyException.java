package org.dar316.contract;

import java.nio.file.Path;

public class ProjectBusyException extends RuntimeException {

    private final transient Path projectDir;

    public ProjectBusyException(Path projectDir) {
        super("Projekt ma już aktywne zadanie: " + projectDir);
        this.projectDir = projectDir;
    }

    public Path projectDir() {
        return projectDir;
    }
}
