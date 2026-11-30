package com.packing.backend.api.packing;

import com.fasterxml.jackson.databind.JsonNode;
import com.packing.backend.api.shared.security.AuthenticatedUser;
import com.packing.backend.api.shared.security.CurrentUser;
import com.packing.backend.core.packing.PackingJobApplicationService;
import com.packing.backend.core.packing.PackingJobApplicationService.CancelPackingJobCommand;
import com.packing.backend.core.packing.PackingJobApplicationService.CreatePackingJobCommand;
import com.packing.backend.core.packing.PackingJobApplicationService.DraftQuery;
import com.packing.backend.core.packing.PackingJobApplicationService.ListPackingJobsQuery;
import com.packing.backend.core.packing.PackingJobApplicationService.PackingJobQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/packing-jobs")
@RequiredArgsConstructor
@Tag(name = "Packing Jobs", description = "Packing runs on a project and their results")
public class PackingJobController {

    private final PackingJobApplicationService jobs;

    @PostMapping
    @Operation(operationId = "createPackingJob",
               summary = "Queue a packing job",
               description = "The body is validated against GET /api/v1/packing/input-schema.")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "A packing job input as described by the input schema",
                                                          required = true,
                                                          content = @Content(schema = @Schema(type = "object")))
    @ApiResponse(responseCode = "202",
                 description = "Job queued",
                 headers = @Header(name = HttpHeaders.LOCATION,
                                   description = "URL of the queued job",
                                   schema = @Schema(type = "string", format = "uri")))
    @ApiResponse(responseCode = "429",
                 description = "The caller has too many jobs waiting or running, or started too many in the last hour; see GET /api/v1/packing/quota",
                 headers = @Header(name = HttpHeaders.RETRY_AFTER,
                                   description = "Seconds until the hourly limit allows another job, when that is what blocks it",
                                   schema = @Schema(type = "integer")))
    public ResponseEntity<PackingJobResponse> create(@CurrentUser AuthenticatedUser caller,
                                                     @PathVariable UUID projectId,
                                                     @RequestBody JsonNode body) {
        PackingJobResponse response = PackingJobResponse.from(jobs.create(new CreatePackingJobCommand(caller.firebaseUid(),
                                                                                                      projectId,
                                                                                                      body.toString())));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                                                  .path("/{jobId}")
                                                  .buildAndExpand(response.id())
                                                  .toUri();
        return ResponseEntity.accepted()
                             .location(location)
                             .body(response);
    }

    @GetMapping
    @Operation(operationId = "listPackingJobs", summary = "List the packing jobs of a project")
    @ApiResponse(responseCode = "200", description = "Page of packing jobs")
    public PackingJobPageResponse list(@CurrentUser AuthenticatedUser caller,
                                       @PathVariable UUID projectId,
                                       @Valid @ParameterObject @ModelAttribute PackingJobListRequest request) {
        return PackingJobPageResponse.from(jobs.list(new ListPackingJobsQuery(
                                                                              caller.firebaseUid(),
                                                                              projectId,
                                                                              request.toCriteria())));
    }

    @GetMapping("/draft")
    @Operation(operationId = "getPackingJobDraft",
               summary = "A ready-to-submit input for the next packing job",
               description = "Prefilled from the job named by `from`, else the caller's newest job in the project, else the project's newest job, else the schema defaults.")
    @ApiResponse(responseCode = "200", description = "The draft")
    public PackingJobDraftResponse draft(@CurrentUser AuthenticatedUser caller,
                                         @PathVariable UUID projectId,
                                         @RequestParam(required = false) UUID from) {
        return PackingJobDraftResponse.from(jobs.draft(new DraftQuery(caller.firebaseUid(), projectId, from)));
    }

    @PostMapping("/{jobId}/cancel")
    @Operation(operationId = "cancelPackingJob",
               summary = "Cancel a queued or running packing job",
               description = "The job is CANCELLED at once and its engine run is stopped shortly after. Cancelling a cancelled job changes nothing.")
    @ApiResponse(responseCode = "200", description = "The cancelled job")
    @ApiResponse(responseCode = "409", description = "The job has already finished, or the project is disabled")
    public PackingJobResponse cancel(@CurrentUser AuthenticatedUser caller,
                                     @PathVariable UUID projectId,
                                     @PathVariable UUID jobId) {
        return PackingJobResponse.from(jobs.cancel(new CancelPackingJobCommand(caller.firebaseUid(), projectId, jobId)));
    }

    @GetMapping("/{jobId}")
    @Operation(operationId = "getPackingJob", summary = "Get a packing job")
    @ApiResponse(responseCode = "200", description = "The packing job")
    public PackingJobResponse get(@CurrentUser AuthenticatedUser caller,
                                  @PathVariable UUID projectId,
                                  @PathVariable UUID jobId) {
        return PackingJobResponse.from(jobs.get(new PackingJobQuery(caller.firebaseUid(), projectId, jobId)));
    }
}
