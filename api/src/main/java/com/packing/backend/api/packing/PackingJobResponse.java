package com.packing.backend.api.packing;

import com.packing.backend.core.packing.PackingJobView;
import com.packing.backend.domain.packing.PackingJobStatus;
import com.packing.backend.domain.packing.ResultStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PackingJobResponse(
        UUID id,
        UUID projectId,
        PackingJobStatus status,
        Integer queuePosition,
        Integer jobsRunning,
        String engineVersion,
        String engineChecksum,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        String failureReason,
        ResultStatus resultStatus,
        String resultFileName,
        String resultContentType,
        Long resultSizeBytes,
        String resultChecksum,
        List<PackingJobResultBinResponse> resultBins,
        PackingJobInputResponse input,
        PackingJobPreviewResponse preview) {

    public static PackingJobResponse from(PackingJobView view) {
        PackingJobView.QueuePosition queue = view.queue();
        return new PackingJobResponse(
                                      view.id(),
                                      view.projectId(),
                                      view.status(),
                                      queue == null ? null : queue.position(),
                                      queue == null ? null : queue.jobsRunning(),
                                      view.engineVersion(),
                                      view.engineChecksum(),
                                      view.createdAt(),
                                      view.startedAt(),
                                      view.finishedAt(),
                                      view.failureReason(),
                                      view.resultStatus(),
                                      view.resultFileName(),
                                      view.resultContentType(),
                                      view.resultSizeBytes(),
                                      view.resultChecksum(),
                                      PackingJobResultBinResponse.listFrom(view.binCount(), view.resultBins(), view.preview()),
                                      view.input() == null ? null : PackingJobInputResponse.from(view.input()),
                                      PackingJobPreviewResponse.from(view.preview()));
    }
}
