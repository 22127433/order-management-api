package com.example.ordermanagement.auth;

import com.example.ordermanagement.security.TokenService;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BrowserSessionService {
    private final JdbcTemplate jdbc;private final UserRepository users;private final TokenService tokens;private final Clock clock;
    private final SecureRandom random=new SecureRandom();
    public BrowserSessionService(JdbcTemplate jdbc,UserRepository users,TokenService tokens,Clock clock){this.jdbc=jdbc;this.users=users;this.tokens=tokens;this.clock=clock;}
    public record Session(TokenResponse token,String refreshToken,long maxAge) {
        @Override public String toString(){return "Session[credentials=[PROTECTED]]";}
    }
    static String hash(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable");}
    }
    @Transactional public Session issue(Long userId){return save(userId,UUID.randomUUID(),clock.instant().plus(Duration.ofDays(14)));}
    private Session save(Long userId,UUID family,Instant expiry){
        byte[] bytes=new byte[32];random.nextBytes(bytes);String raw=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("INSERT INTO refresh_tokens(id,user_id,token_hash,family_id,expires_at) VALUES (?,?,?,?,?)",UUID.randomUUID(),userId,hash(raw),family,expiry.atOffset(ZoneOffset.UTC));
        return new Session(tokens.issue(users.findById(userId).orElseThrow()),raw,Math.max(0,Duration.between(clock.instant(),expiry).getSeconds()));
    }
    @Transactional public Session rotate(String raw){
        if(raw==null || !raw.matches("[A-Za-z0-9_-]{43}")){return null;}
        var rows=jdbc.queryForList("SELECT id,user_id,family_id,expires_at,used_at,revoked FROM refresh_tokens WHERE token_hash=?",hash(raw));
        if(rows.isEmpty()){return null;}var row=rows.getFirst();
        UUID family=(UUID)row.get("family_id");lockFamily(family);
        rows=jdbc.queryForList("SELECT id,user_id,family_id,expires_at,used_at,revoked FROM refresh_tokens WHERE token_hash=? FOR UPDATE",hash(raw));
        if(rows.isEmpty()){return null;}row=rows.getFirst();
        Instant expires=((java.sql.Timestamp)row.get("expires_at")).toInstant();
        // Return failure rather than throw: family revocation must commit before the controller returns 401.
        if(Boolean.TRUE.equals(row.get("revoked")) || row.get("used_at")!=null || !expires.isAfter(clock.instant())){
            jdbc.update("UPDATE refresh_tokens SET revoked=true WHERE family_id=?",family);return null;
        }
        jdbc.update("UPDATE refresh_tokens SET used_at=? WHERE id=?",clock.instant().atOffset(ZoneOffset.UTC),row.get("id"));
        return save(((Number)row.get("user_id")).longValue(),family,expires);
    }
    @Transactional public void revoke(String raw){
        if(raw!=null&&raw.matches("[A-Za-z0-9_-]{43}")){
            var families=jdbc.queryForList("SELECT family_id FROM refresh_tokens WHERE token_hash=?",UUID.class,hash(raw));
            if(!families.isEmpty()){lockFamily(families.getFirst());jdbc.update("UPDATE refresh_tokens SET revoked=true WHERE family_id=?",families.getFirst());}
        }
    }
    private void lockFamily(UUID family){
        // Serialize all token rows in a family before taking row locks, including logout/reuse races.
        // Hash collisions only serialize unrelated families; no application-local lock is involved.
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",family.toString());
    }
    @Scheduled(fixedDelayString="PT24H",initialDelayString="PT24H")
    @Transactional public void cleanup(){jdbc.update("DELETE FROM refresh_tokens WHERE expires_at<?",clock.instant().minus(Duration.ofDays(14)).atOffset(ZoneOffset.UTC));}
}
