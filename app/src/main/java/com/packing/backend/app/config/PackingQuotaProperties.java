package com.packing.backend.app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties(prefix = "app.packing.quota")
public record PackingQuotaProperties(
        @DefaultValue("2") int maxActiveJobs,
        @DefaultValue("10") int maxJobsPerHour,
        @DefaultValue("10m") Duration maxRuntime) {
}
