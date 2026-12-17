package com.groupphoto.consensus.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.oidc.enabled", havingValue = "true")
class OidcIdentityConfiguration {
    @Bean
    ClientRegistrationRepository oidcClients(@Value("${app.oidc.issuer}") String issuer,
                                             @Value("${app.oidc.client-id}") String clientId,
                                             @Value("${app.oidc.client-secret}") String clientSecret,
                                             @Value("${app.oidc.redirect-uri}") String redirectUri) {
        if (clientSecret.isBlank()) throw new IllegalArgumentException("An OIDC client secret is required");
        return new ClientRegistrationRepository() {
            private ClientRegistration registration;

            @Override
            public synchronized ClientRegistration findByRegistrationId(String registrationId) {
                if (!"frame".equals(registrationId)) return null;
                if (registration == null) {
                    // A failed lookup leaves discovery available to the next login attempt.
                    registration = ClientRegistrations.fromOidcIssuerLocation(issuer).registrationId(registrationId)
                            .clientId(clientId).clientSecret(clientSecret)
                            .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                            .redirectUri(redirectUri).scope("openid", "profile").build();
                }
                return registration;
            }
        };
    }

    @Bean
    OAuth2UserService<OidcUserRequest, OidcUser> applicationOidcUsers(AccountDirectory accounts) {
        var verifiedUsers = new OidcUserService();
        return request -> {
            OidcUser user = verifiedUsers.loadUser(request);
            if (user.getIssuer() == null || user.getSubject() == null || user.getSubject().isBlank()) {
                throw new OAuth2AuthenticationException("invalid_id_token");
            }
            String fullName = user.getFullName();
            String displayName = fullName == null || fullName.isBlank() ? user.getPreferredUsername() : fullName;
            String userId = accounts.oidcUserId(user.getIssuer().toString(), user.getSubject(), displayName);
            return new ApplicationOidcUser(user, userId);
        };
    }
}
