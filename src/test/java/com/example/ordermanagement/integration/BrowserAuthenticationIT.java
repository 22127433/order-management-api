package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import com.example.ordermanagement.auth.*;
import java.time.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@SpringBootTest @AutoConfigureMockMvc @Testcontainers
class BrowserAuthenticationIT extends com.example.ordermanagement.support.AuthenticatedIntegrationTest {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>("postgres:17-alpine");
    @DynamicPropertySource static void db(DynamicPropertyRegistry r){r.add("spring.datasource.url",DB::getJdbcUrl);r.add("spring.datasource.username",DB::getUsername);r.add("spring.datasource.password",DB::getPassword);}
    @Autowired BrowserSessionService sessions;@Autowired JdbcTemplate jdbc;
    @BeforeEach void clean(){jdbc.execute("TRUNCATE refresh_tokens");}
    @Test void rotationAndReuseRevocationCommitOnPostgres(){
        var original=sessions.issue(adminId);var next=sessions.rotate(original.refreshToken());assertThat(next).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_hash=?",Long.class,original.refreshToken())).isZero();
        assertThat(sessions.rotate(original.refreshToken())).isNull();assertThat(sessions.rotate(next.refreshToken())).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE NOT revoked",Long.class)).isZero();
    }
    @Test void expiresWithoutSleepingAndLogoutRevokesTheFamily(){
        var token=sessions.issue(adminId);jdbc.update("UPDATE refresh_tokens SET expires_at=?",Instant.EPOCH.atOffset(ZoneOffset.UTC));assertThat(sessions.rotate(token.refreshToken())).isNull();
        var active=sessions.issue(adminId);sessions.revoke(active.refreshToken());assertThat(sessions.rotate(active.refreshToken())).isNull();
    }
    @Test void missingCsrfIsForbiddenAndInvalidRefreshReturnsUnauthorized() throws Exception {
        mvc.perform(post("/api/auth/refresh")).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/refresh").with(csrf())).andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(post("/api/auth/logout").with(csrf())).andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/logout").with(csrf()).header("Origin","https://evil.example").header("Host","localhost")).andExpect(status().isForbidden());
    }
    @Test void csrfCookieAndRefreshCookieWorkWithRealDoubleSubmit() throws Exception {
        var csrfResponse=mvc.perform(get("/api/auth/csrf")).andExpect(status().isNoContent()).andReturn().getResponse();
        var xsrf=csrfResponse.getCookie("XSRF-TOKEN");assertThat(xsrf).isNotNull();
        var token=sessions.issue(adminId);
        var response=mvc.perform(post("/api/auth/refresh").cookie(xsrf,new jakarta.servlet.http.Cookie("REFRESH_TOKEN",token.refreshToken())).header("X-XSRF-TOKEN",xsrf.getValue()))
            .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getHeaders("Set-Cookie")).anySatisfy(value->assertThat(value).contains("HttpOnly","SameSite=Strict","Path=/api/auth"));
        assertThat(response.getContentAsString()).contains("accessToken").doesNotContain("refreshToken");
    }
    @Test void encodedRouteStillRequiresCsrf() throws Exception {
        mvc.perform(post(java.net.URI.create("/api/auth/%72efresh"))).andExpect(status().isForbidden());
    }
    @Test void concurrentRotationAndLogoutNeverLeaveAnActiveFamily() throws Exception {
        var token=sessions.issue(adminId);var start=new java.util.concurrent.CountDownLatch(1);var executor=authenticatedExecutor(2);
        try{
            var a=executor.submit(()->{start.await(5,java.util.concurrent.TimeUnit.SECONDS);return sessions.rotate(token.refreshToken());});
            var b=executor.submit(()->{start.await(5,java.util.concurrent.TimeUnit.SECONDS);sessions.revoke(token.refreshToken());return true;});
            start.countDown();a.get(20,java.util.concurrent.TimeUnit.SECONDS);b.get(20,java.util.concurrent.TimeUnit.SECONDS);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE NOT revoked",Long.class)).isZero();
        }finally{executor.shutdownNow();}
    }
}
