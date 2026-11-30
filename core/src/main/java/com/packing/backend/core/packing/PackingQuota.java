package com.packing.backend.core.packing;

import com.packing.backend.domain.packing.PackingJob;
import com.packing.backend.domain.user.UserRole;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record PackingQuota(int maxActiveJobs, int maxJobsPerHour, long maxRuntimeSeconds) {

    public static final Duration WINDOW = Duration.ofHours(1);

    static final String MAX_RUNTIME_POINTER = "/maxRuntimeSeconds";

    public PackingQuota {
        if (maxActiveJobs < 1) {
            throw new IllegalArgumentException("maxActiveJobs must be positive");
        }
        if (maxJobsPerHour < 1) {
            throw new IllegalArgumentException("maxJobsPerHour must be positive");
        }
        if (maxRuntimeSeconds < PackingJob.MIN_RUNTIME_SECONDS || maxRuntimeSeconds > PackingJob.MAX_RUNTIME_SECONDS) {
            throw new IllegalArgumentException("maxRuntimeSeconds must be between " + PackingJob.MIN_RUNTIME_SECONDS + " and "
                    + PackingJob.MAX_RUNTIME_SECONDS);
        }
    }

    public static Instant windowStart(Instant now) {
        return now.minus(WINDOW);
    }

    public long maxRuntimeSecondsFor(UserRole role) {
        return isLimited(role) ? maxRuntimeSeconds : PackingJob.MAX_RUNTIME_SECONDS;
    }

    public void requireRuntimeAllowed(UserRole role, long requestedSeconds) {
        long allowed = maxRuntimeSecondsFor(role);
        if (requestedSeconds > allowed) {
            throw new PackingInputRejectedException("The time limit is longer than your account allows",
                                                    Map.of(MAX_RUNTIME_POINTER, "Your time limit can be at most " + duration(allowed)));
        }
    }

    public void requireSubmittable(PackingUsage usage, Instant now) {
        if (!isLimited(usage.role())) {
            return;
        }
        if (usage.activeJobs() >= maxActiveJobs) {
            throw new PackingQuotaExceededException("You already have " + jobs(maxActiveJobs)
                    + " waiting or running, the most allowed at once. Wait for one to finish, or cancel one, and try again.",
                                                    null);
        }
        Instant retryAt = hourlyRetryAt(usage);
        if (retryAt != null) {
            Duration wait = roundedUpToSeconds(Duration.between(now, retryAt));
            throw new PackingQuotaExceededException("You can start at most " + jobs(maxJobsPerHour) + " per hour. Try again in "
                    + minutes(wait) + ".", wait);
        }
    }

    public PackingQuotaView viewOf(PackingUsage usage) {
        boolean limited = isLimited(usage.role());
        Instant retryAt = limited ? hourlyRetryAt(usage) : null;
        boolean canSubmit = !limited || usage.activeJobs() < maxActiveJobs && retryAt == null;
        return new PackingQuotaView(limited,
                                    usage.activeJobs(),
                                    maxActiveJobs,
                                    usage.jobsInWindow(),
                                    maxJobsPerHour,
                                    maxRuntimeSecondsFor(usage.role()),
                                    canSubmit,
                                    retryAt);
    }

    private Instant hourlyRetryAt(PackingUsage usage) {
        List<Instant> recent = usage.createdInWindow();
        int excess = recent.size() - maxJobsPerHour;
        return excess < 0 ? null
                          : recent.get(excess)
                                  .plus(WINDOW);
    }

    private static boolean isLimited(UserRole role) {
        return role != UserRole.ADMIN;
    }

    private static Duration roundedUpToSeconds(Duration duration) {
        long seconds = Math.max(1, duration.toSeconds() + (duration.toNanosPart() > 0 ? 1 : 0));
        return Duration.ofSeconds(seconds);
    }

    private static String jobs(int count) {
        return count == 1 ? "1 packing job" : count + " packing jobs";
    }

    private static String minutes(Duration wait) {
        long minutes = Math.ceilDiv(wait.toSeconds(), 60);
        return minutes == 1 ? "1 minute" : minutes + " minutes";
    }

    private static String duration(long seconds) {
        if (seconds % 60 == 0) {
            long minutes = seconds / 60;
            return minutes == 1 ? "1 minute" : minutes + " minutes";
        }
        return seconds == 1 ? "1 second" : seconds + " seconds";
    }
}
