package com.packing.backend.core.packing;

import com.packing.backend.domain.packing.PackingJob;
import com.packing.backend.domain.user.UserRole;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

class PackingQuotaTest {

    private static final Instant      NOW   = Instant.parse("2026-11-30T12:00:00Z");
    private static final PackingQuota QUOTA = new PackingQuota(2, 3, 600);

    @Test
    void allowsAUserBelowEveryLimit() {
        PackingUsage usage = usage(UserRole.USER, 1, NOW.minusSeconds(60), NOW.minusSeconds(30));

        assertThatCode(() -> QUOTA.requireSubmittable(usage, NOW)).doesNotThrowAnyException();
        assertThat(QUOTA.viewOf(usage)).isEqualTo(new PackingQuotaView(true, 1, 2, 2, 3, 600, true, null));
    }

    @Test
    void refusesAUserWhoAlreadyHasTheMostJobsWaitingOrRunningWithoutARetryTime() {
        PackingUsage usage = usage(UserRole.USER, 2);

        assertThatThrownBy(() -> QUOTA.requireSubmittable(usage, NOW))
                                                                      .isInstanceOfSatisfying(PackingQuotaExceededException.class, e -> {
                                                                          assertThat(e.getMessage()).isEqualTo(
                                                                                                               "You already have 2 packing jobs waiting or running, the most allowed at once. Wait for one to finish, or cancel one, and try again.");
                                                                          assertThat(e.retryAfter()).isEmpty();
                                                                      });
        assertThat(QUOTA.viewOf(usage)
                        .canSubmit()).isFalse();
    }

    @Test
    void refusesTheHourlyLimitUntilTheOldestJobInTheWindowLeavesIt() {
        PackingUsage usage = usage(UserRole.USER, 0, NOW.minusSeconds(1_000), NOW.minusSeconds(3_000), NOW.minusSeconds(2_000));

        assertThatThrownBy(() -> QUOTA.requireSubmittable(usage, NOW))
                                                                      .isInstanceOfSatisfying(PackingQuotaExceededException.class, e -> {
                                                                          assertThat(e.getMessage()).isEqualTo(
                                                                                                               "You can start at most 3 packing jobs per hour. Try again in 10 minutes.");
                                                                          assertThat(e.retryAfter()).contains(Duration.ofSeconds(600));
                                                                      });
        assertThat(QUOTA.viewOf(usage)).isEqualTo(new PackingQuotaView(true, 0, 2, 3, 3, 600, false, NOW.plusSeconds(600)));
    }

    @Test
    void waitsForEnoughJobsToLeaveTheWindowWhenItHoldsMoreThanTheLimit() {
        PackingUsage usage = usage(UserRole.USER,
                                   0,
                                   NOW.minusSeconds(3_500),
                                   NOW.minusSeconds(3_000),
                                   NOW.minusSeconds(2_000),
                                   NOW.minusSeconds(100));

        assertThat(QUOTA.viewOf(usage)
                        .retryAt()).isEqualTo(NOW.plusSeconds(600));
    }

    @Test
    void roundsTheRetryTimeUpToAWholeSecond() {
        PackingUsage usage = usage(UserRole.USER,
                                   0,
                                   NOW.minusSeconds(3_000),
                                   NOW.minusSeconds(2_000),
                                   NOW.minus(Duration.ofSeconds(3_599, 500_000_000)));

        assertThatThrownBy(() -> QUOTA.requireSubmittable(usage, NOW))
                                                                      .isInstanceOfSatisfying(PackingQuotaExceededException.class, e -> {
                                                                          assertThat(e.retryAfter()).contains(Duration.ofSeconds(1));
                                                                          assertThat(e.getMessage()).endsWith("Try again in 1 minute.");
                                                                      });
    }

    @Test
    void reportsTheLimitOnJobsWaitingOrRunningBeforeTheHourlyOne() {
        PackingUsage usage = usage(UserRole.USER, 2, NOW.minusSeconds(3), NOW.minusSeconds(2), NOW.minusSeconds(1));

        assertThatThrownBy(() -> QUOTA.requireSubmittable(usage, NOW))
                                                                      .isInstanceOfSatisfying(PackingQuotaExceededException.class,
                                                                                              e -> assertThat(e.retryAfter()).isEmpty());
    }

    @Test
    void anAdminIsNotLimited() {
        PackingUsage usage = usage(UserRole.ADMIN, 5, NOW.minusSeconds(3), NOW.minusSeconds(2), NOW.minusSeconds(1), NOW);

        assertThatCode(() -> QUOTA.requireSubmittable(usage, NOW)).doesNotThrowAnyException();
        assertThatCode(() -> QUOTA.requireRuntimeAllowed(UserRole.ADMIN, PackingJob.MAX_RUNTIME_SECONDS)).doesNotThrowAnyException();
        assertThat(QUOTA.viewOf(usage)).isEqualTo(new PackingQuotaView(false, 5, 2, 4, 3, PackingJob.MAX_RUNTIME_SECONDS, true, null));
    }

    @Test
    void capsTheTimeLimitOfAUserAtTheConfiguredRuntime() {
        assertThatCode(() -> QUOTA.requireRuntimeAllowed(UserRole.USER, 600)).doesNotThrowAnyException();
        assertThatThrownBy(() -> QUOTA.requireRuntimeAllowed(UserRole.USER, 601))
                                                                                 .isInstanceOfSatisfying(PackingInputRejectedException.class,
                                                                                                         e -> assertThat(e.errors()).containsExactly(
                                                                                                                                                     entry("/maxRuntimeSeconds",
                                                                                                                                                           "Your time limit can be at most 10 minutes")));
    }

    @Test
    void namesACapThatIsNotWholeMinutesInSeconds() {
        assertThatThrownBy(() -> new PackingQuota(1, 1, 90).requireRuntimeAllowed(UserRole.USER, 91))
                                                                                                     .isInstanceOfSatisfying(PackingInputRejectedException.class,
                                                                                                                             e -> assertThat(e.errors()).containsValue(
                                                                                                                                                                       "Your time limit can be at most 90 seconds"));
    }

    @Test
    void refusesALimitOutsideWhatAJobAccepts() {
        assertThatThrownBy(() -> new PackingQuota(0, 1, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PackingQuota(1, 0, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PackingQuota(1, 1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PackingQuota(1, 1, PackingJob.MAX_RUNTIME_SECONDS + 1)).isInstanceOf(IllegalArgumentException.class);
    }

    private static PackingUsage usage(UserRole role, int activeJobs, Instant... createdInWindow) {
        return new PackingUsage(role, activeJobs, List.of(createdInWindow));
    }
}
