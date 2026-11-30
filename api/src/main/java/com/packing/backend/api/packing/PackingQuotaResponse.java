package com.packing.backend.api.packing;

import com.packing.backend.core.packing.PackingQuotaView;

import java.time.Instant;

public record PackingQuotaResponse(
        boolean canSubmit,
        int activeJobs,
        Integer maxActiveJobs,
        int jobsInLastHour,
        Integer maxJobsPerHour,
        Instant retryAt,
        long maxRuntimeSeconds) {

    public static PackingQuotaResponse from(PackingQuotaView view) {
        return new PackingQuotaResponse(view.canSubmit(),
                                        view.activeJobs(),
                                        view.limited() ? view.maxActiveJobs() : null,
                                        view.jobsInLastHour(),
                                        view.limited() ? view.maxJobsPerHour() : null,
                                        view.retryAt(),
                                        view.maxRuntimeSeconds());
    }
}
