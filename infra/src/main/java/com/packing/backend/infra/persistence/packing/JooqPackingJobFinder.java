package com.packing.backend.infra.persistence.packing;

import com.packing.backend.core.packing.PackingJobListCriteria;
import com.packing.backend.core.packing.PackingJobView;
import com.packing.backend.core.packing.PackingJobView.QueuePosition;
import com.packing.backend.core.packing.PackingUsage;
import com.packing.backend.core.packing.port.out.PackingJobFinder;
import com.packing.backend.core.shared.Page;
import com.packing.backend.core.shared.SortDirection;
import com.packing.backend.domain.packing.PackingJobId;
import com.packing.backend.domain.packing.PackingJobStatus;
import com.packing.backend.domain.project.ProjectId;
import com.packing.backend.domain.user.UserId;
import com.packing.backend.domain.user.UserRole;
import com.packing.backend.infra.persistence.jooq.tables.PackingJobs;
import com.packing.backend.infra.persistence.shared.Paging;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.Record2;
import org.jooq.SortField;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.packing.backend.infra.persistence.jooq.tables.PackingJobs.PACKING_JOBS;
import static com.packing.backend.infra.persistence.jooq.tables.Users.USERS;
import static com.packing.backend.infra.persistence.packing.PackingJobQueries.SEARCH_TEXT;
import static com.packing.backend.infra.persistence.packing.PackingJobQueries.STATUS_RANK;
import static com.packing.backend.infra.persistence.shared.JooqConditions.instantRange;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.lower;
import static org.jooq.impl.DSL.row;
import static org.jooq.impl.DSL.selectCount;

@Repository
@RequiredArgsConstructor
public class JooqPackingJobFinder implements PackingJobFinder {

    private final DSLContext dsl;

    @Override
    public Page<PackingJobView> listInProject(ProjectId projectId, PackingJobListCriteria criteria) {
        Condition condition = listCondition(projectId, criteria);

        List<SortField<?>> orderBy = List.of(
                                             order(primarySort(criteria.sort()), criteria.direction(), isNullable(criteria.sort())),
                                             order(PACKING_JOBS.ID, criteria.direction(), false));
        Page<PackingJobView> page = Paging.fetch(dsl,
                                                 dsl.select(PackingJobQueries.VIEW_FIELDS)
                                                    .from(PACKING_JOBS)
                                                    .where(condition),
                                                 orderBy,
                                                 criteria.page(),
                                                 PackingJobQueries::toView);
        return new Page<>(withQueuePositions(page.content()), page.page(), page.size(), page.totalElements());
    }

    private static Condition listCondition(ProjectId projectId, PackingJobListCriteria criteria) {
        Condition condition = PackingJobQueries.inProject(projectId);
        if (criteria.search() != null) {
            condition = condition.and(SEARCH_TEXT.contains(criteria.search()
                                                                   .toLowerCase(Locale.ROOT)));
        }
        if (!criteria.statuses()
                     .isEmpty()) {
            condition = condition.and(PACKING_JOBS.STATUS.in(criteria.statuses()));
        }
        condition = condition.and(instantRange(PACKING_JOBS.CREATED_AT, criteria.createdAt()));
        condition = condition.and(instantRange(PACKING_JOBS.STARTED_AT, criteria.startedAt()));
        condition = condition.and(instantRange(PACKING_JOBS.FINISHED_AT, criteria.finishedAt()));
        return condition;
    }

    private static Field<?> primarySort(PackingJobListCriteria.SortField sort) {
        return switch (sort) {
            case STATUS -> STATUS_RANK;
            case MAX_RUNTIME_SECONDS -> PACKING_JOBS.MAX_RUNTIME_SECONDS;
            case ENGINE_VERSION -> lower(PACKING_JOBS.ENGINE_VERSION);
            case CREATED_AT -> PACKING_JOBS.CREATED_AT;
            case STARTED_AT -> PACKING_JOBS.STARTED_AT;
            case FINISHED_AT -> PACKING_JOBS.FINISHED_AT;
            case RESULT_FILE_NAME -> lower(PACKING_JOBS.RESULT_FILE_NAME);
            case RESULT_SIZE_BYTES -> PACKING_JOBS.RESULT_SIZE_BYTES;
        };
    }

    private static boolean isNullable(PackingJobListCriteria.SortField sort) {
        return switch (sort) {
            case ENGINE_VERSION, STARTED_AT, FINISHED_AT, RESULT_FILE_NAME, RESULT_SIZE_BYTES -> true;
            default -> false;
        };
    }

    private static SortField<?> order(Field<?> field, SortDirection direction, boolean nullsLast) {
        SortField<?> ordered = direction == SortDirection.ASC ? field.asc() : field.desc();
        return nullsLast ? ordered.nullsLast() : ordered;
    }

    @Override
    public Optional<PackingJobView> detailInProject(ProjectId projectId, PackingJobId jobId) {
        return dsl.select(PackingJobQueries.VIEW_FIELDS)
                  .from(PACKING_JOBS)
                  .where(PackingJobQueries.inProject(projectId)
                                          .and(PACKING_JOBS.ID.eq(jobId)))
                  .fetchOptional(PackingJobQueries::toView)
                  .map(view -> withQueuePositions(List.of(view)).getFirst());
    }

    private List<PackingJobView> withQueuePositions(List<PackingJobView> views) {
        List<PackingJobId> queued = views.stream()
                                         .filter(view -> view.status() == PackingJobStatus.QUEUED)
                                         .map(view -> new PackingJobId(view.id()))
                                         .toList();
        if (queued.isEmpty()) {
            return views;
        }
        Map<UUID, QueuePosition> positions = queuePositions(queued);
        return views.stream()
                    .map(view -> view.withQueue(positions.get(view.id())))
                    .toList();
    }

    private Map<UUID, QueuePosition> queuePositions(List<PackingJobId> jobIds) {
        PackingJobs ahead = PACKING_JOBS.as("ahead");
        PackingJobs running = PACKING_JOBS.as("running");
        Field<Integer> position = field(selectCount().from(ahead)
                                                     .where(ahead.STATUS.eq(PackingJobStatus.QUEUED)
                                                                        .and(row(ahead.CREATED_AT, ahead.ID).lt(PACKING_JOBS.CREATED_AT,
                                                                                                                PACKING_JOBS.ID)))).plus(1);
        Field<Integer> jobsRunning = field(selectCount().from(running)
                                                        .where(running.STATUS.eq(PackingJobStatus.RUNNING)));
        return dsl.select(PACKING_JOBS.ID, position, jobsRunning)
                  .from(PACKING_JOBS)
                  .where(PACKING_JOBS.ID.in(jobIds)
                                        .and(PACKING_JOBS.STATUS.eq(PackingJobStatus.QUEUED)))
                  .fetchMap(record -> record.value1()
                                            .value(),
                            record -> new QueuePosition(record.value2(), record.value3()));
    }

    @Override
    public Optional<PackingJobView> latestOwnInProject(ProjectId projectId, UserId userId) {
        return latest(PackingJobQueries.inProject(projectId)
                                       .and(PACKING_JOBS.CREATED_BY.eq(userId)));
    }

    @Override
    public Optional<PackingJobView> latestInProject(ProjectId projectId) {
        return latest(PackingJobQueries.inProject(projectId));
    }

    private Optional<PackingJobView> latest(Condition condition) {
        return dsl.select(PackingJobQueries.VIEW_FIELDS)
                  .from(PACKING_JOBS)
                  .where(condition.and(PackingJobQueries.STRUCTURED))
                  .orderBy(PACKING_JOBS.CREATED_AT.desc(), PACKING_JOBS.ID.desc())
                  .limit(1)
                  .fetchOptional(PackingJobQueries::toView);
    }

    @Override
    public List<PackingJobId> findUndispatched(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }

        return dsl.select(PACKING_JOBS.ID)
                  .from(PACKING_JOBS)
                  .where(PACKING_JOBS.STATUS.eq(PackingJobStatus.QUEUED)
                                            .and(PACKING_JOBS.DISPATCHED_AT.isNull()))
                  .orderBy(PACKING_JOBS.CREATED_AT.asc(), PACKING_JOBS.ID.asc())
                  .limit(limit)
                  .fetch(PACKING_JOBS.ID);
    }

    @Override
    public PackingUsage usageOf(UserId userId, Instant windowStart) {
        Field<Integer> activeJobs = field(selectCount().from(PACKING_JOBS)
                                                       .where(PACKING_JOBS.CREATED_BY.eq(userId)
                                                                                     .and(PACKING_JOBS.STATUS.in(PackingJobStatus.QUEUED,
                                                                                                                 PackingJobStatus.RUNNING))));
        Record2<UserRole, Integer> user = dsl.select(USERS.ROLE, activeJobs)
                                             .from(USERS)
                                             .where(USERS.ID.eq(userId))
                                             .fetchSingle();
        List<Instant> createdInWindow = dsl.select(PACKING_JOBS.CREATED_AT)
                                           .from(PACKING_JOBS)
                                           .where(PACKING_JOBS.CREATED_BY.eq(userId)
                                                                         .and(PACKING_JOBS.CREATED_AT.ge(windowStart)))
                                           .orderBy(PACKING_JOBS.CREATED_AT)
                                           .fetch(PACKING_JOBS.CREATED_AT);
        return new PackingUsage(user.value1(), user.value2(), createdInWindow);
    }
}
