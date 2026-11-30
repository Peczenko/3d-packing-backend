package com.packing.backend.app.config;

import com.packing.backend.core.packing.PackingQuota;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class PackingQuotaConfiguration {

    @Bean
    public PackingQuota packingQuota(PackingQuotaProperties properties) {
        return new PackingQuota(properties.maxActiveJobs(),
                                properties.maxJobsPerHour(),
                                properties.maxRuntime()
                                          .toSeconds());
    }
}
