package com.example.ordermanagement.auth;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import com.example.ordermanagement.security.TokenService;

class BrowserSessionTest {
    @Test void hashIsDeterministicButDoesNotStoreTheCredential(){
        String raw="opaque-token";assertThat(BrowserSessionService.hash(raw)).hasSize(64).isEqualTo(BrowserSessionService.hash(raw)).doesNotContain(raw);
    }
    @Test void malformedTokensNeverQueryDatabase(){
        var jdbc=mock(JdbcTemplate.class);var service=new BrowserSessionService(jdbc,mock(UserRepository.class),mock(TokenService.class),Clock.systemUTC());
        assertThat(service.rotate(null)).isNull();assertThat(service.rotate("bad")).isNull();service.revoke("bad");verifyNoInteractions(jdbc);
    }
    @Test void usedTokensRevokeFamilyWithoutThrowingRollbackException(){
        var jdbc=mock(JdbcTemplate.class);String raw="a".repeat(43);UUID family=UUID.randomUUID();
        when(jdbc.queryForList(anyString(),any(Object[].class))).thenReturn(List.of(Map.of("id",UUID.randomUUID(),"user_id",1L,"family_id",family,"expires_at",java.sql.Timestamp.from(Instant.parse("2030-01-01T00:00:00Z")),"used_at",java.sql.Timestamp.from(Instant.EPOCH),"revoked",false)));
        var service=new BrowserSessionService(jdbc,mock(UserRepository.class),mock(TokenService.class),Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"),ZoneOffset.UTC));
        assertThat(service.rotate(raw)).isNull();verify(jdbc).update("UPDATE refresh_tokens SET revoked=true WHERE family_id=?",family);
    }
}
