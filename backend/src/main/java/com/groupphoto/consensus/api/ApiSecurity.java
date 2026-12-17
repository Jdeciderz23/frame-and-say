package com.groupphoto.consensus.api;

import java.io.IOException;
import java.net.URI;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.groupphoto.consensus.identity.AccountModeration;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authorization.AuthenticatedAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

@Configuration
class ApiSecurity {
    @Bean
    SecurityFilterChain apiSecurityFilterChain(HttpSecurity http, OpaqueTokenIntrospector tokens,
                                               AccountModeration moderation, ObjectMapper json) throws Exception {
        AuthenticationEntryPoint unauthorized = (request, response, failure) -> {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            problem(json, response, HttpStatus.UNAUTHORIZED, "A valid bearer token is required");
        };

        return http
                // Requests authenticate with an explicit header. No browser-managed credentials are accepted.
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET, "/api/health", "/actuator/health", "/actuator/health/**",
                                "/api/auth/session").permitAll()
                        .anyRequest().access(activeAccount(moderation)))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler((request, response, failure) ->
                                problem(json, response, HttpStatus.FORBIDDEN, "Access denied")))
                .oauth2ResourceServer(resource -> resource
                        .authenticationEntryPoint(unauthorized)
                        .opaqueToken(config -> config.introspector(tokens)))
                .build();
    }

    @Bean
    @Order(1)
    @ConditionalOnProperty(name = "app.oidc.enabled", havingValue = "true")
    SecurityFilterChain browserSecurity(HttpSecurity http, ClientRegistrationRepository clients,
                                        OAuth2UserService<OidcUserRequest, OidcUser> users,
                                        AccountModeration moderation, ObjectMapper json,
                                        @Value("${app.oidc.frontend-origin}") URI frontendOrigin) throws Exception {
        var resolver = new DefaultOAuth2AuthorizationRequestResolver(clients, "/oauth2/authorization");
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce().andThen(
                builder -> builder.additionalParameters(params -> params.put("prompt", "login"))));
        var loginFailure = new SimpleUrlAuthenticationFailureHandler(frontendOrigin.resolve("/events?login=failed").toString());
        return http
                .securityMatcher(request -> request.getHeader(HttpHeaders.AUTHORIZATION) == null)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.GET, "/api/health", "/actuator/health", "/actuator/health/**",
                                "/api/auth/session", "/oauth2/authorization/frame", "/login/oauth2/code/frame").permitAll()
                        .anyRequest().access(activeAccount(moderation)))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, failure) ->
                                problem(json, response, HttpStatus.UNAUTHORIZED, "Sign in to continue"))
                        .accessDeniedHandler((request, response, failure) -> {
                            var authentication = SecurityContextHolder.getContext().getAuthentication();
                            if (authentication == null) {
                                problem(json, response, HttpStatus.UNAUTHORIZED, "Sign in to continue");
                            } else {
                                problem(json, response, HttpStatus.FORBIDDEN, "Access denied");
                            }
                        }))
                .oauth2Login(login -> login
                        .authorizedClientRepository(new HttpSessionOAuth2AuthorizedClientRepository())
                        .authorizationEndpoint(auth -> auth.authorizationRequestResolver(resolver))
                        .userInfoEndpoint(info -> info.oidcUserService(users))
                        .defaultSuccessUrl(frontendOrigin.resolve("/events?login=ok").toString(), true)
                        .failureHandler(loginFailure)
                        .withObjectPostProcessor(new ObjectPostProcessor<OAuth2AuthorizationRequestRedirectFilter>() {
                            @Override
                            public <O extends OAuth2AuthorizationRequestRedirectFilter> O postProcess(O filter) {
                                filter.setAuthenticationFailureHandler(loginFailure);
                                return filter;
                            }
                        }))
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .deleteCookies("JSESSIONID")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                .build();
    }

    private static AuthorizationManager<RequestAuthorizationContext> activeAccount(AccountModeration moderation) {
        return AuthorizationManagers.allOf(AuthenticatedAuthorizationManager.authenticated(),
                (authentication, context) -> new AuthorizationDecision(!moderation.isSuspended(authentication.get().getName())));
    }

    private static void problem(ObjectMapper json, HttpServletResponse response, HttpStatus status, String detail)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(status, detail));
    }
}
