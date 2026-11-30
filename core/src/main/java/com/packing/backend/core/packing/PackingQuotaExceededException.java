package com.packing.backend.core.packing;

import java.time.Duration;
import java.util.Optional;

public class PackingQuotaExceededException extends RuntimeException {

    private final Duration retryAfter;

    public PackingQuotaExceededException(String message, Duration retryAfter) {
        super(message);
        this.retryAfter = retryAfter;
    }

    public Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }
}
