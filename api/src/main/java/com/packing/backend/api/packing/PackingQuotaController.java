package com.packing.backend.api.packing;

import com.packing.backend.api.shared.security.AuthenticatedUser;
import com.packing.backend.api.shared.security.CurrentUser;
import com.packing.backend.core.packing.PackingJobApplicationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/packing")
@RequiredArgsConstructor
@Tag(name = "Packing Jobs", description = "Packing runs on a project and their results")
public class PackingQuotaController {

    private final PackingJobApplicationService jobs;

    @GetMapping("/quota")
    @Operation(operationId = "getPackingQuota",
               summary = "The caller's packing limits and how much of them is in use",
               description = "Jobs waiting or running and jobs started in the last hour count across all of the caller's projects. "
                       + "A null maximum means no limit. retryAt is when the hourly limit next allows a job, set only while it blocks one.")
    @ApiResponse(responseCode = "200", description = "The caller's packing quota")
    public PackingQuotaResponse quota(@CurrentUser AuthenticatedUser caller) {
        return PackingQuotaResponse.from(jobs.quota(caller.firebaseUid()));
    }
}
