package com.groupphoto.consensus.identity;

import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

final class ApplicationOidcUser extends DefaultOidcUser {
    private final String userId;

    ApplicationOidcUser(OidcUser verified, String userId) {
        super(verified.getAuthorities(), verified.getIdToken(), verified.getUserInfo());
        this.userId = userId;
    }

    @Override
    public String getName() {
        return userId;
    }
}
