package com.packing.backend.core.packing;

import java.time.Instant;

public record PackingQuotaView(
        boolean limited,
        int activeJobs,
        int maxActiveJobs,
        int jobsInLastHour,
        int maxJobsPerHour,
        long maxRuntimeSeconds,
        boolean canSubmit,
        Instant retryAt) {
}
