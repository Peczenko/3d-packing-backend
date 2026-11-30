CREATE INDEX ix_packing_jobs_active
    ON packing_jobs (status, created_at, id)
    WHERE status IN ('QUEUED', 'RUNNING');

CREATE INDEX ix_packing_jobs_creator_created
    ON packing_jobs (created_by, created_at);
