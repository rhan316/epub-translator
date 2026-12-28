package org.dar316.contract;

public enum JobStatus {
    SUCCEEDED,
    BLOCKED_GLOSSARY_REVIEW,
    FAILED,
    INTERRUPTED,
    CANCELLED,
    TIMED_OUT;

    public boolean successful() {
        return this == SUCCEEDED;
    }

    public boolean resumable() {
        return this == INTERRUPTED || this == BLOCKED_GLOSSARY_REVIEW || this == FAILED || this == TIMED_OUT;
    }
}
