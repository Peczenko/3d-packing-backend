package com.packing.backend.api.packing;

import com.packing.backend.core.notification.port.out.ErrorAlerter;
import com.packing.backend.core.packing.PackingJobApplicationService;
import com.packing.backend.core.packing.PackingJobApplicationService.CancelPackingJobCommand;
import com.packing.backend.core.packing.PackingJobApplicationService.CreatePackingJobCommand;
import com.packing.backend.core.packing.PackingJobApplicationService.DraftQuery;
import com.packing.backend.core.packing.PackingJobApplicationService.DraftSource;
import com.packing.backend.core.packing.PackingJobApplicationService.ListPackingJobsQuery;
import com.packing.backend.core.packing.PackingJobApplicationService.OmittedItem;
import com.packing.backend.core.packing.PackingJobApplicationService.PackingJobDraft;
import com.packing.backend.core.packing.PackingJobApplicationService.PackingJobQuery;
import com.packing.backend.core.packing.PackingInputInvalidException;
import com.packing.backend.core.packing.PackingInputRejectedException;
import com.packing.backend.core.packing.PackingInputSchemaChangedException;
import com.packing.backend.core.packing.PackingJobInputView;
import com.packing.backend.core.packing.PackingJobListCriteria;
import com.packing.backend.core.packing.PackingJobView;
import com.packing.backend.core.packing.PackingQuotaExceededException;
import com.packing.backend.core.shared.Page;
import com.packing.backend.core.shared.SortDirection;
import com.packing.backend.domain.packing.PackingJobStatus;
import com.packing.backend.domain.packing.PackingPreview;
import com.packing.backend.domain.packing.PreviewQuality;
import com.packing.backend.domain.packing.PreviewModel;
import com.packing.backend.domain.packing.ResultBin;
import com.packing.backend.domain.packing.ResultStatus;
import com.packing.backend.domain.shared.ResourceConflictException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PackingJobController.class)
@AutoConfigureMockMvc(addFilters = false)
class PackingJobControllerTest {

    private static final String UID        = "firebase-uid-1";
    private static final UUID   PROJECT_ID = UUID.randomUUID();

    private static final UUID                FILE_ID = UUID.fromString("0b6c3c1e-4c4f-4a39-9b5e-2b8c2e6b1f00");
    private static final String              BODY    = "{\"maxRuntimeSeconds\":120,\"items\":[{\"fileId\":\"" + FILE_ID + "\",\"copies\":3}]}";
    private static final PackingJobInputView INPUT   = new PackingJobInputView(1,
                                                                               120,
                                                                               "{\"seed\":7}",
                                                                               List.of(new PackingJobInputView.Item(FILE_ID, "bunny.obj", 3)));

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PackingJobApplicationService jobs;

    @MockitoBean
    private ErrorAlerter alerter;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aQueuedJobShowsItsPlaceInTheQueueAndHowManyJobsAreRunning() throws Exception {
        authenticate();
        UUID jobId = UUID.randomUUID();
        when(jobs.get(any())).thenReturn(view(jobId, new PackingJobView.QueuePosition(3, 2)));

        mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs/{jobId}", PROJECT_ID, jobId))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.queuePosition").value(3))
               .andExpect(jsonPath("$.jobsRunning").value(2));
    }

    @Test
    void createAnswers429WithRetryAfterWhenTheHourlyLimitIsReached() throws Exception {
        authenticate();
        when(jobs.create(any())).thenThrow(new PackingQuotaExceededException("You can start at most 10 packing jobs per hour. Try again in 2 minutes.",
                                                                             Duration.ofSeconds(90)));

        mockMvc.perform(post("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID)
                                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                                     .content(BODY))
               .andExpect(status().isTooManyRequests())
               .andExpect(header().string("Retry-After", "90"))
               .andExpect(jsonPath("$.title").value("Packing limit reached"))
               .andExpect(jsonPath("$.detail").value("You can start at most 10 packing jobs per hour. Try again in 2 minutes."));
    }

    @Test
    void createAnswers429WithoutRetryAfterWhenTooManyJobsAreWaitingOrRunning() throws Exception {
        authenticate();
        when(jobs.create(any())).thenThrow(new PackingQuotaExceededException("You already have 2 packing jobs waiting or running.", null));

        mockMvc.perform(post("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID)
                                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                                     .content(BODY))
               .andExpect(status().isTooManyRequests())
               .andExpect(header().doesNotExist("Retry-After"));
    }

    @Test
    void createPassesTheBodyThroughAndAnswers202WithTheStoredInput() throws Exception {
        authenticate();
        UUID jobId = UUID.randomUUID();
        when(jobs.create(any())).thenReturn(view(jobId));

        mockMvc.perform(post("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID)
                                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                                     .content(BODY))
               .andExpect(status().isAccepted())
               .andExpect(header().string("Location", containsString("/packing-jobs/" + jobId)))
               .andExpect(jsonPath("$.status").value("QUEUED"))
               .andExpect(jsonPath("$.queuePosition").value(nullValue()))
               .andExpect(jsonPath("$.maxRuntimeSeconds").doesNotExist())
               .andExpect(jsonPath("$.input.schemaVersion").value(1))
               .andExpect(jsonPath("$.input.maxRuntimeSeconds").value(120))
               .andExpect(jsonPath("$.input.parameters.seed").value(7))
               .andExpect(jsonPath("$.input.items[0].fileId").value(FILE_ID.toString()))
               .andExpect(jsonPath("$.input.items[0].fileName").value("bunny.obj"))
               .andExpect(jsonPath("$.input.items[0].copies").value(3))
               .andExpect(jsonPath("$.preview.status").value("NONE"))
               .andExpect(jsonPath("$.preview.models").isEmpty());

        ArgumentCaptor<CreatePackingJobCommand> command = ArgumentCaptor.forClass(CreatePackingJobCommand.class);
        verify(jobs).create(command.capture());
        assertThat(command.getValue()).isEqualTo(new CreatePackingJobCommand(UID, PROJECT_ID, BODY));
    }

    @Test
    void createReportsSchemaViolationsAs400ByPointer() throws Exception {
        authenticate();
        when(jobs.create(any())).thenThrow(new PackingInputInvalidException(Map.of("/items/0/copies", "must have a maximum value of 200")));

        mockMvc.perform(post("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID)
                                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                                     .content(BODY))
               .andExpect(status().isBadRequest())
               .andExpect(jsonPath("$.title").value("Validation failed"))
               .andExpect(jsonPath("$.errors['/items/0/copies']").value("must have a maximum value of 200"));
    }

    @Test
    void createReportsUnusableItemsAs422ByPointer() throws Exception {
        authenticate();
        when(jobs.create(any())).thenThrow(new PackingInputRejectedException(Map.of("/items/0/fileId", "File is not available in this project")));

        mockMvc.perform(post("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID)
                                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                                     .content(BODY))
               .andExpect(status().isUnprocessableEntity())
               .andExpect(jsonPath("$.errors['/items/0/fileId']").value("File is not available in this project"));
    }

    @Test
    void createReportsAStaleSchemaAs409() throws Exception {
        authenticate();
        when(jobs.create(any())).thenThrow(new PackingInputSchemaChangedException());

        mockMvc.perform(post("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID)
                                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                                     .content(BODY))
               .andExpect(status().isConflict())
               .andExpect(jsonPath("$.detail").value("Input schema changed; reload the form"));
    }

    @Test
    void createRejectsABodyThatIsNotJsonBeforeReachingCore() throws Exception {
        authenticate();

        mockMvc.perform(post("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID)
                                                                                     .contentType(MediaType.APPLICATION_JSON)
                                                                                     .content("{"))
               .andExpect(status().isBadRequest());

        verify(jobs, never()).create(any());
    }

    @Test
    void cancelAnswersWithTheCancelledJob() throws Exception {
        authenticate();
        UUID jobId = UUID.randomUUID();
        PackingJobView view = view(jobId);
        when(jobs.cancel(any())).thenReturn(new PackingJobView(jobId,
                                                               PROJECT_ID,
                                                               PackingJobStatus.CANCELLED,
                                                               null,
                                                               null,
                                                               view.createdAt(),
                                                               null,
                                                               null,
                                                               null,
                                                               ResultStatus.NONE,
                                                               null,
                                                               null,
                                                               null,
                                                               null,
                                                               0,
                                                               List.of(),
                                                               INPUT,
                                                               PackingPreview.NONE,
                                                               null));

        mockMvc.perform(post("/api/v1/projects/{projectId}/packing-jobs/{jobId}/cancel", PROJECT_ID, jobId))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.id").value(jobId.toString()))
               .andExpect(jsonPath("$.status").value("CANCELLED"));

        verify(jobs).cancel(new CancelPackingJobCommand(UID, PROJECT_ID, jobId));
    }

    @Test
    void cancelOfAFinishedJobIs409() throws Exception {
        authenticate();
        when(jobs.cancel(any())).thenThrow(new ResourceConflictException("Packing job has already finished"));

        mockMvc.perform(post("/api/v1/projects/{projectId}/packing-jobs/{jobId}/cancel", PROJECT_ID, UUID.randomUUID()))
               .andExpect(status().isConflict());
    }

    @Test
    void aLegacyJobIsShownWithANullInput() throws Exception {
        authenticate();
        UUID jobId = UUID.randomUUID();
        PackingJobView legacy = new PackingJobView(jobId,
                                                   PROJECT_ID,
                                                   PackingJobStatus.SUCCEEDED,
                                                   null,
                                                   null,
                                                   Instant.parse("2026-08-01T10:15:30Z"),
                                                   null,
                                                   null,
                                                   null,
                                                   ResultStatus.READY,
                                                   null,
                                                   null,
                                                   null,
                                                   null,
                                                   0,
                                                   List.of(),
                                                   null,
                                                   PackingPreview.NONE,
                                                   null);
        when(jobs.get(any())).thenReturn(legacy);

        mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs/{jobId}", PROJECT_ID, jobId))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.input").value(nullValue()));
    }

    @Test
    void listMapsAllCriteriaAndReturnsStandardPageFields() throws Exception {
        authenticate();
        when(jobs.list(any())).thenReturn(new Page<>(List.of(view(UUID.randomUUID())), 0, 20, 1));

        mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID)
                                                                                    .param("search", "  engine  ")
                                                                                    .param("status", "RUNNING", "FAILED")
                                                                                    .param("createdFrom", "2026-01-01T00:00:00Z")
                                                                                    .param("createdBefore", "2027-01-01T00:00:00Z")
                                                                                    .param("startedFrom", "2026-02-01T00:00:00Z")
                                                                                    .param("startedBefore", "2026-12-01T00:00:00Z")
                                                                                    .param("finishedFrom", "2026-03-01T00:00:00Z")
                                                                                    .param("finishedBefore", "2026-11-01T00:00:00Z")
                                                                                    .param("sort", "finishedAt")
                                                                                    .param("direction", "DESC"))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.content.length()").value(1))
               .andExpect(jsonPath("$.page").value(0))
               .andExpect(jsonPath("$.size").value(20))
               .andExpect(jsonPath("$.totalElements").value(1))
               .andExpect(jsonPath("$.totalPages").value(1));

        ArgumentCaptor<ListPackingJobsQuery> query = ArgumentCaptor.forClass(ListPackingJobsQuery.class);
        verify(jobs).list(query.capture());
        assertThat(query.getValue()
                        .firebaseUid()).isEqualTo(UID);
        assertThat(query.getValue()
                        .projectId()).isEqualTo(PROJECT_ID);
        assertThat(query.getValue()
                        .criteria()
                        .page()
                        .page()).isZero();
        assertThat(query.getValue()
                        .criteria()
                        .page()
                        .size()).isEqualTo(20);
        assertThat(query.getValue()
                        .criteria()
                        .search()).isEqualTo("engine");
        assertThat(query.getValue()
                        .criteria()
                        .statuses()).containsExactlyInAnyOrder(PackingJobStatus.RUNNING, PackingJobStatus.FAILED);
        assertThat(query.getValue()
                        .criteria()
                        .createdAt()).hasToString("InstantRange[from=2026-01-01T00:00:00Z, before=2027-01-01T00:00:00Z]");
        assertThat(query.getValue()
                        .criteria()
                        .startedAt()).hasToString("InstantRange[from=2026-02-01T00:00:00Z, before=2026-12-01T00:00:00Z]");
        assertThat(query.getValue()
                        .criteria()
                        .finishedAt()).hasToString("InstantRange[from=2026-03-01T00:00:00Z, before=2026-11-01T00:00:00Z]");
        assertThat(query.getValue()
                        .criteria()
                        .sort()).isEqualTo(PackingJobListCriteria.SortField.FINISHED_AT);
        assertThat(query.getValue()
                        .criteria()
                        .direction()).isEqualTo(SortDirection.DESC);
    }

    @Test
    void listDefaultsToCreatedAtDescending() throws Exception {
        authenticate();
        when(jobs.list(any())).thenReturn(new Page<>(List.of(), 0, 20, 0));

        mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID))
               .andExpect(status().isOk());

        ArgumentCaptor<ListPackingJobsQuery> query = ArgumentCaptor.forClass(ListPackingJobsQuery.class);
        verify(jobs).list(query.capture());
        assertThat(query.getValue()
                        .criteria()
                        .sort()).isEqualTo(PackingJobListCriteria.SortField.CREATED_AT);
        assertThat(query.getValue()
                        .criteria()
                        .direction()).isEqualTo(SortDirection.DESC);
    }

    @Test
    void listDefaultsCustomSortDirectionToAscendingAndAcceptsEverySortField() throws Exception {
        authenticate();
        when(jobs.list(any())).thenReturn(new Page<>(List.of(), 0, 20, 0));

        List<String> sorts = List.of("status",
                                     "maxRuntimeSeconds",
                                     "engineVersion",
                                     "createdAt",
                                     "startedAt",
                                     "finishedAt",
                                     "resultFileName",
                                     "resultSizeBytes");
        for (String sort : sorts) {
            mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID).param("sort", sort))
                   .andExpect(status().isOk());
        }

        ArgumentCaptor<ListPackingJobsQuery> query = ArgumentCaptor.forClass(ListPackingJobsQuery.class);
        verify(jobs, org.mockito.Mockito.times(sorts.size())).list(query.capture());
        assertThat(query.getAllValues())
                                        .extracting(value -> value.criteria()
                                                                  .sort())
                                        .containsExactly(PackingJobListCriteria.SortField.STATUS,
                                                         PackingJobListCriteria.SortField.MAX_RUNTIME_SECONDS,
                                                         PackingJobListCriteria.SortField.ENGINE_VERSION,
                                                         PackingJobListCriteria.SortField.CREATED_AT,
                                                         PackingJobListCriteria.SortField.STARTED_AT,
                                                         PackingJobListCriteria.SortField.FINISHED_AT,
                                                         PackingJobListCriteria.SortField.RESULT_FILE_NAME,
                                                         PackingJobListCriteria.SortField.RESULT_SIZE_BYTES);
        assertThat(query.getAllValues())
                                        .allSatisfy(value -> assertThat(value.criteria()
                                                                             .direction()).isEqualTo(SortDirection.ASC));
    }

    @Test
    void listRejectsInvalidSearchAndRangeQueryParameters() throws Exception {
        authenticate();

        for (String search : List.of("  ab  ", "x".repeat(101))) {
            mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID).param("search", search))
                   .andExpect(status().isBadRequest());
        }
        for (String field : List.of("createdFrom", "createdBefore", "startedFrom", "startedBefore", "finishedFrom", "finishedBefore")) {
            mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID).param(field, "not-a-timestamp"))
                   .andExpect(status().isBadRequest());
        }
        for (String prefix : List.of("created", "started", "finished")) {
            mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID)
                                                                                        .param(prefix + "From", "2026-01-01T00:00:00Z")
                                                                                        .param(prefix + "Before", "2026-01-01T00:00:00Z"))
                   .andExpect(status().isBadRequest());
            mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID)
                                                                                        .param(prefix + "From", "2026-01-02T00:00:00Z")
                                                                                        .param(prefix + "Before", "2026-01-01T00:00:00Z"))
                   .andExpect(status().isBadRequest());
        }
    }

    @Test
    void listRejectsUnknownStatusSortAndDirection() throws Exception {
        authenticate();

        for (String[] parameter : List.of(new String[] { "status", "UNKNOWN" },
                                          new String[] { "sort", "unknown" },
                                          new String[] { "direction", "SIDEWAYS" })) {
            mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs", PROJECT_ID)
                                                                                        .param(parameter[0], parameter[1]))
                   .andExpect(status().isBadRequest());
        }
    }

    @Test
    void detailPassesBothProjectAndJobIdsToCore() throws Exception {
        authenticate();
        UUID jobId = UUID.randomUUID();
        when(jobs.get(any())).thenReturn(view(jobId));

        mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs/{jobId}", PROJECT_ID, jobId))
               .andExpect(status().isOk());

        verify(jobs).get(new PackingJobQuery(UID, PROJECT_ID, jobId));
    }

    @Test
    void detailNumbersTheFilledContainersFromOne() throws Exception {
        authenticate();
        UUID jobId = UUID.randomUUID();
        when(jobs.get(any())).thenReturn(new PackingJobView(jobId,
                                                            PROJECT_ID,
                                                            PackingJobStatus.SUCCEEDED,
                                                            "v0.0.5",
                                                            "a".repeat(64),
                                                            Instant.parse("2026-11-11T10:15:30Z"),
                                                            Instant.parse("2026-11-11T10:15:31Z"),
                                                            Instant.parse("2026-11-11T10:16:31Z"),
                                                            null,
                                                            ResultStatus.READY,
                                                            "packed.obj",
                                                            "model/obj",
                                                            12L,
                                                            "b".repeat(64),
                                                            2,
                                                            List.of(new ResultBin(7, "1".repeat(64)), new ResultBin(5, "2".repeat(64))),
                                                            INPUT,
                                                            PackingPreview.PENDING,
                                                            null));

        mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs/{jobId}", PROJECT_ID, jobId))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.resultStatus").value("READY"))
               .andExpect(jsonPath("$.resultBins.length()").value(2))
               .andExpect(jsonPath("$.resultBins[0].number").value(1))
               .andExpect(jsonPath("$.resultBins[0].sizeBytes").value(7))
               .andExpect(jsonPath("$.resultBins[1].number").value(2))
               .andExpect(jsonPath("$.resultBins[1].checksum").value("2".repeat(64)))
               .andExpect(jsonPath("$.resultBins[0].previews").isEmpty());
    }

    @Test
    void detailListsEveryContainerAndItsPreviewsWhileTheResultIsStillBeingWritten() throws Exception {
        authenticate();
        UUID jobId = UUID.randomUUID();
        PackingPreview preview = PackingPreview.ready(List.of(new PreviewModel(PreviewQuality.HIGH, 30, 3_000)),
                                                      List.of(List.of(new PreviewModel(PreviewQuality.HIGH, 20, 2_000)),
                                                              List.of(new PreviewModel(PreviewQuality.HIGH, 10, 1_000))));
        when(jobs.get(any())).thenReturn(new PackingJobView(jobId,
                                                            PROJECT_ID,
                                                            PackingJobStatus.SUCCEEDED,
                                                            "v0.0.5",
                                                            "a".repeat(64),
                                                            Instant.parse("2026-11-11T10:15:30Z"),
                                                            Instant.parse("2026-11-11T10:15:31Z"),
                                                            Instant.parse("2026-11-11T10:16:31Z"),
                                                            null,
                                                            ResultStatus.PENDING,
                                                            null,
                                                            null,
                                                            null,
                                                            null,
                                                            2,
                                                            List.of(),
                                                            INPUT,
                                                            preview,
                                                            null));

        mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs/{jobId}", PROJECT_ID, jobId))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.resultStatus").value("PENDING"))
               .andExpect(jsonPath("$.resultChecksum").value(nullValue()))
               .andExpect(jsonPath("$.resultBins.length()").value(2))
               .andExpect(jsonPath("$.resultBins[1].number").value(2))
               .andExpect(jsonPath("$.resultBins[1].sizeBytes").value(nullValue()))
               .andExpect(jsonPath("$.resultBins[1].checksum").value(nullValue()))
               .andExpect(jsonPath("$.resultBins[1].previews[0].triangles").value(10));
    }

    @Test
    void detailListsEachContainersPreviewModels() throws Exception {
        authenticate();
        UUID jobId = UUID.randomUUID();
        PackingPreview preview = PackingPreview.ready(List.of(new PreviewModel(PreviewQuality.HIGH, 30, 3_000)),
                                                      List.of(List.of(new PreviewModel(PreviewQuality.HIGH, 20, 2_000),
                                                                      new PreviewModel(PreviewQuality.LOW, 5, 500)),
                                                              List.of(new PreviewModel(PreviewQuality.HIGH, 10, 1_000))));
        when(jobs.get(any())).thenReturn(new PackingJobView(jobId,
                                                            PROJECT_ID,
                                                            PackingJobStatus.SUCCEEDED,
                                                            "v0.0.5",
                                                            "a".repeat(64),
                                                            Instant.parse("2026-11-11T10:15:30Z"),
                                                            Instant.parse("2026-11-11T10:15:31Z"),
                                                            Instant.parse("2026-11-11T10:16:31Z"),
                                                            null,
                                                            ResultStatus.READY,
                                                            "packed.obj",
                                                            "model/obj",
                                                            12L,
                                                            "b".repeat(64),
                                                            2,
                                                            List.of(new ResultBin(7, "1".repeat(64)), new ResultBin(5, "2".repeat(64))),
                                                            INPUT,
                                                            preview,
                                                            null));

        mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs/{jobId}", PROJECT_ID, jobId))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.preview.models.length()").value(1))
               .andExpect(jsonPath("$.resultBins[0].previews.length()").value(2))
               .andExpect(jsonPath("$.resultBins[0].previews[0].quality").value("LOW"))
               .andExpect(jsonPath("$.resultBins[0].previews[0].triangles").value(5))
               .andExpect(jsonPath("$.resultBins[1].previews.length()").value(1))
               .andExpect(jsonPath("$.resultBins[1].previews[0].sizeBytes").value(1_000));
    }

    @Test
    void draftPassesTheOptionalSourceJobAndReturnsTheSubmittableInput() throws Exception {
        authenticate();
        UUID from = UUID.randomUUID();
        UUID gone = UUID.randomUUID();
        when(jobs.draft(new DraftQuery(UID, PROJECT_ID, from))).thenReturn(new PackingJobDraft(DraftSource.SELECTED_JOB,
                                                                                               from,
                                                                                               INPUT,
                                                                                               List.of(new OmittedItem(gone, "gone.obj")),
                                                                                               List.of("/parameters/angle")));

        mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs/draft", PROJECT_ID).param("from", from.toString()))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.source").value("SELECTED_JOB"))
               .andExpect(jsonPath("$.sourceJobId").value(from.toString()))
               .andExpect(jsonPath("$.input.schemaVersion").value(1))
               .andExpect(jsonPath("$.input.maxRuntimeSeconds").value(120))
               .andExpect(jsonPath("$.input.parameters.seed").value(7))
               .andExpect(jsonPath("$.input.items[0].fileName").value("bunny.obj"))
               .andExpect(jsonPath("$.omittedItems[0].fileName").value("gone.obj"))
               .andExpect(jsonPath("$.resetFields[0]").value("/parameters/angle"));
    }

    @Test
    void draftWithoutASourceJobAsksCoreForTheDefault() throws Exception {
        authenticate();
        when(jobs.draft(new DraftQuery(UID, PROJECT_ID, null))).thenReturn(new PackingJobDraft(DraftSource.DEFAULTS,
                                                                                               null,
                                                                                               new PackingJobInputView(1, 60, "{}", List.of()),
                                                                                               List.of(),
                                                                                               List.of()));

        mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs/draft", PROJECT_ID))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.source").value("DEFAULTS"))
               .andExpect(jsonPath("$.sourceJobId").value(nullValue()))
               .andExpect(jsonPath("$.input.items").isEmpty());
    }

    @Test
    void draftRejectsAMalformedSourceJobId() throws Exception {
        authenticate();

        mockMvc.perform(get("/api/v1/projects/{projectId}/packing-jobs/draft", PROJECT_ID).param("from", "nope"))
               .andExpect(status().isBadRequest());

        verify(jobs, never()).draft(any());
    }

    private void authenticate() {
        Jwt jwt = Jwt.withTokenValue("token")
                     .header("alg", "RS256")
                     .subject(UID)
                     .claim("email", "ada@example.com")
                     .claim("name", "Ada Lovelace")
                     .claim("email_verified", true)
                     .build();
        SecurityContextHolder.getContext()
                             .setAuthentication(
                                                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    private static PackingJobView view(UUID jobId) {
        return view(jobId, null);
    }

    private static PackingJobView view(UUID jobId, PackingJobView.QueuePosition queue) {
        return new PackingJobView(jobId,
                                  PROJECT_ID,
                                  PackingJobStatus.QUEUED,
                                  null,
                                  null,
                                  Instant.parse("2026-08-01T10:15:30Z"),
                                  null,
                                  null,
                                  null,
                                  ResultStatus.NONE,
                                  null,
                                  null,
                                  null,
                                  null,
                                  0,
                                  List.of(),
                                  INPUT,
                                  PackingPreview.NONE,
                                  queue);
    }
}
