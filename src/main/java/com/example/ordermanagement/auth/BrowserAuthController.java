package com.example.ordermanagement.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController @RequestMapping("/api/auth") @SecurityRequirements
@Tag(name="Browser authentication",description="Same-origin HttpOnly refresh cookie; X-XSRF-TOKEN required for unsafe cookie-auth endpoints. Access JWT stays in browser memory.")
public class BrowserAuthController {
    private final AuthService auth;private final BrowserSessionService sessions;private final boolean secure;
    public BrowserAuthController(AuthService auth,BrowserSessionService sessions,@Value("${app.browser.cookie-secure:false}") boolean secure){this.auth=auth;this.sessions=sessions;this.secure=secure;}
    @GetMapping("/csrf") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void csrf(CsrfToken token){token.getToken();}
    @PostMapping("/web/login") @Operation(summary="Sign in a browser and issue an HttpOnly refresh cookie")
    public ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest body,HttpServletRequest request){
        origin(request);TokenResponse access=auth.login(body);var session=sessions.issue(access.user().id());return response(session);
    }
    @PostMapping("/refresh") @Operation(summary="Rotate a refresh token",description="Old-token reuse revokes its family and returns 401. Rotation does not extend the original 14-day expiry.")
    public ResponseEntity<?> refresh(@CookieValue(name="REFRESH_TOKEN",required=false) String raw,HttpServletRequest request){
        origin(request);var session=sessions.rotate(raw);
        if(session==null){return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.SET_COOKIE,cookie("",0)).body(new com.example.ordermanagement.common.ApiError(java.time.Instant.now(),401,"Unauthorized","Refresh session is invalid or expired",request.getRequestURI(),java.util.List.of()));}
        return response(session);
    }
    @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> logout(@CookieValue(name="REFRESH_TOKEN",required=false) String raw,HttpServletRequest request){
        origin(request);sessions.revoke(raw);return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).header(HttpHeaders.SET_COOKIE,cookie("",0)).build();
    }
    private ResponseEntity<TokenResponse> response(BrowserSessionService.Session session){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Pragma","no-cache").header(HttpHeaders.SET_COOKIE,cookie(session.refreshToken(),session.maxAge())).body(session.token());}
    private String cookie(String raw,long age){return ResponseCookie.from("REFRESH_TOKEN",raw).httpOnly(true).secure(secure).sameSite("Strict").path("/api/auth").maxAge(age).build().toString();}
    private void origin(HttpServletRequest request){
        String origin=request.getHeader("Origin");if(origin==null){return;}
        try{var uri=java.net.URI.create(origin);if((!"http".equals(uri.getScheme())&&!"https".equals(uri.getScheme())) || !uri.getRawAuthority().equalsIgnoreCase(request.getHeader("Host"))){throw new AccessDeniedException("Cross-origin authentication is not allowed");}}
        catch(IllegalArgumentException e){throw new AccessDeniedException("Invalid origin");}
    }
}
