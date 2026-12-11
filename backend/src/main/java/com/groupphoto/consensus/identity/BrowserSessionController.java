package com.groupphoto.consensus.identity;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BrowserSessionController {
    private final boolean oidcEnabled;

    BrowserSessionController(@Value("${app.oidc.enabled:false}") boolean oidcEnabled) {
        this.oidcEnabled = oidcEnabled;
    }

    @GetMapping("/api/auth/session")
    ResponseEntity<SessionState> session(Authentication authentication, HttpServletRequest request) {
        var state = new SessionState(oidcEnabled, null, null);
        if (authentication != null && authentication.getPrincipal() instanceof ApplicationOidcUser user) {
            var token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
            state = new SessionState(true, user.getName(), token.getToken());
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(state);
    }

    record SessionState(boolean oidcEnabled, String userId, String csrfToken) {}
}
