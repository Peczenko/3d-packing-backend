package com.packing.backend.infra.persistence.packing;

import com.packing.backend.domain.user.Email;
import com.packing.backend.domain.user.FirebaseUid;
import com.packing.backend.domain.user.User;
import com.packing.backend.domain.user.UserId;
import com.packing.backend.domain.user.Username;
import com.packing.backend.infra.TestcontainersConfiguration;
import com.packing.backend.infra.persistence.shared.AggregateWriter;
import com.packing.backend.infra.persistence.user.JooqUserRepository;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jooq.JooqTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.packing.backend.infra.persistence.jooq.tables.Users.USERS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@JooqTest
@Import(TestcontainersConfiguration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class PackingSubmissionLockIT {

    private static final String LOCK_NOT_AVAILABLE = "55P03";

    @Autowired
    private DSLContext dsl;

    private UserId user;

    @BeforeEach
    void createUser() {
        String name = "lock-" + UUID.randomUUID()
                                    .toString()
                                    .substring(0, 8);
        User registered = User.register(new FirebaseUid(name),
                                        new Email(name + "@example.com"),
                                        new Username(name),
                                        name,
                                        Instant.now()
                                               .truncatedTo(ChronoUnit.MICROS));
        new JooqUserRepository(dsl, new AggregateWriter(dsl)).save(registered);
        user = registered.id();
    }

    @AfterEach
    void deleteUser() {
        dsl.deleteFrom(USERS)
           .where(USERS.ID.eq(user))
           .execute();
    }

    @Test
    void aSecondSubmissionByTheSameUserWaitsForTheFirstButAReferencingInsertDoesNot() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> dsl.transaction(configuration -> {
            new JooqPackingJobRepository(configuration.dsl(), new AggregateWriter(configuration.dsl())).lockSubmissionsBy(user);
            locked.countDown();
            assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
        }));
        try {
            assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> dsl.transaction(configuration -> configuration.dsl()
                                                                                   .select(USERS.ID)
                                                                                   .from(USERS)
                                                                                   .where(USERS.ID.eq(user))
                                                                                   .forNoKeyUpdate()
                                                                                   .noWait()
                                                                                   .fetch()))
                                                                                             .satisfies(e -> assertThat(sqlStateOf(e)).isEqualTo(LOCK_NOT_AVAILABLE));
            assertThatCode(() -> dsl.transaction(configuration -> configuration.dsl()
                                                                               .select(USERS.ID)
                                                                               .from(USERS)
                                                                               .where(USERS.ID.eq(user))
                                                                               .forKeyShare()
                                                                               .noWait()
                                                                               .fetch())).doesNotThrowAnyException();
        } finally {
            release.countDown();
            holder.get(30, TimeUnit.SECONDS);
        }
    }

    private static String sqlStateOf(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
