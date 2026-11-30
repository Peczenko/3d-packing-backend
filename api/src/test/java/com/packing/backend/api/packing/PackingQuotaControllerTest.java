package com.packing.backend.api.packing;

import com.packing.backend.core.notification.port.out.ErrorAlerter;
import com.packing.backend.core.packing.PackingJobApplicationService;
import com.packing.backend.core.packing.PackingQuotaView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PackingQuotaController.class)
@AutoConfigureMockMvc(addFilters = false)
class PackingQuotaControllerTest {

    private static final String UID = "firebase-uid-1";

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
    void reportsTheCallersUsageAndLimits() throws Exception {
        authenticate();
        when(jobs.quota(UID)).thenReturn(new PackingQuotaView(true, 1, 2, 10, 10, 600, false, Instant.parse("2026-11-30T12:10:00Z")));

        mockMvc.perform(get("/api/v1/packing/quota"))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.canSubmit").value(false))
               .andExpect(jsonPath("$.activeJobs").value(1))
               .andExpect(jsonPath("$.maxActiveJobs").value(2))
               .andExpect(jsonPath("$.jobsInLastHour").value(10))
               .andExpect(jsonPath("$.maxJobsPerHour").value(10))
               .andExpect(jsonPath("$.retryAt").value("2026-11-30T12:10:00Z"))
               .andExpect(jsonPath("$.maxRuntimeSeconds").value(600));
    }

    @Test
    void anUnlimitedCallerHasNoMaximums() throws Exception {
        authenticate();
        when(jobs.quota(UID)).thenReturn(new PackingQuotaView(false, 4, 2, 12, 10, 7_200, true, null));

        mockMvc.perform(get("/api/v1/packing/quota"))
               .andExpect(status().isOk())
               .andExpect(jsonPath("$.canSubmit").value(true))
               .andExpect(jsonPath("$.maxActiveJobs").value(nullValue()))
               .andExpect(jsonPath("$.maxJobsPerHour").value(nullValue()))
               .andExpect(jsonPath("$.maxRuntimeSeconds").value(7_200));
    }

    private static void authenticate() {
        Jwt jwt = Jwt.withTokenValue("token")
                     .header("alg", "none")
                     .subject(UID)
                     .claim("email", "alex@example.com")
                     .claim("email_verified", true)
                     .build();
        SecurityContextHolder.getContext()
                             .setAuthentication(new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }
}
