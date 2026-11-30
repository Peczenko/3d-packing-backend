package com.packing.backend.core.packing;

import com.packing.backend.domain.user.UserRole;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record PackingUsage(UserRole role, int activeJobs, List<Instant> createdInWindow) {

    public PackingUsage {
        Objects.requireNonNull(role, "role");
        if (activeJobs < 0) {
            throw new IllegalArgumentException("activeJobs must not be negative");
        }
        createdInWindow = createdInWindow.stream()
                                         .sorted()
                                         .toList();
    }

    public int jobsInWindow() {
        return createdInWindow.size();
    }
}
