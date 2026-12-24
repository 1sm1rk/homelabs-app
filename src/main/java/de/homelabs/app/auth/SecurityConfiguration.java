package de.homelabs.app.auth;

import java.util.LinkedHashMap;

import java.util.Map;
import java.net.URI;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.mapping.GrantedAuthoritiesMapper;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizedClientManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestHeaderRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import de.homelabs.app.mfe.MfeGate;
import de.homelabs.app.mfe.MfeRegistry;

/**
 * The login gate of the backend for frontend.
 *
 * <p>Everything but the liveness probe needs a session. A page navigation without one is
 * sent to the Keycloak login; an htmx request or a call to ({@code /bff/**},
 * {@code /api/**}, {@code /mfe/**}) gets a plain 401 instead, because a script cannot
 * follow a login redirect — the shell turns the 401 into a full-page sign-in.
 *
 * <p>The tokens of a login are kept in the HTTP session (and with it in Postgres), not in
 * an in-memory service: a session that survives a restart must still be able to call the
 * backends. CSRF follows the single-page-application shape — a cookie the shell reads and
 * sends back as a header on every write.
 *
 * <p>Sign-out ends the app session only; the realm's own SSO session lives on.
 */
@Configuration
public class SecurityConfiguration {

    /** Registration id of the realm client in {@code application.yml}. */
    public static final String REGISTRATION_ID = "keycloak";

    static final String LOGIN_ERROR_PAGE = "/shell/login-error.html";

    /**
     * Same origin for everything; no inline scripts or styles anywhere (constructed
     * stylesheets are not affected). The login form posts to the realm.
     */
    private static final String CONTENT_SECURITY_POLICY = "default-src 'self'; script-src 'self'; "
            + "style-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; "
            // Signing out is a form post that the browser follows on to the identity provider.
            + "form-action 'self' ";

    @Bean
    SecurityFilterChain appSecurityFilterChain(HttpSecurity http, MfeRegistry registry,
            ClientRegistrationRepository registrations,
            @Value("${spring.security.oauth2.client.provider.keycloak.issuer-uri}") URI issuer) throws Exception {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        MfeGate gate = new MfeGate(registry);
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/health").permitAll()
                        // Shell scripts, styles, icons and chrome texts: static, no data.
                        .requestMatchers(HttpMethod.GET, "/shell/**").permitAll()
                        // Stage one: the person holds the MFE's role (unknown id → denied).
                        .requestMatchers(paths.matcher("/mfe/{id}/**"), paths.matcher("/api/{id}/**")).access(gate)
                        .anyRequest().authenticated())
                // A failed sign-in (e.g. two racing in parallel tabs) lands on a static
                // page with one way back, not on a non-existent /login.
                .oauth2Login(login -> login.failureUrl(LOGIN_ERROR_PAGE))
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(entryPoint()))
                .csrf(csrf -> csrf.spa())
                .logout(logout -> logout
                        .logoutRequestMatcher(PathPatternRequestMatcher.withDefaults()
                                .matcher(HttpMethod.POST, "/bff/logout"))
                        .logoutSuccessHandler(logoutAtProvider(registrations))
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies("APPSESSION"))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                CONTENT_SECURITY_POLICY + issuer.getScheme() + "://" + issuer.getAuthority()))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.SAME_ORIGIN)));
        return http.build();
    }

    /**
     * Ends the sign-in at the identity provider too: with its session still alive, the start
     * page would sign the person straight back in.
     */
    private static LogoutSuccessHandler logoutAtProvider(ClientRegistrationRepository registrations) {
        OidcClientInitiatedLogoutSuccessHandler handler = new OidcClientInitiatedLogoutSuccessHandler(registrations);
        handler.setPostLogoutRedirectUri("{baseUrl}/");
        // Used where the provider announces no end-session endpoint.
        handler.setDefaultTargetUrl("/");
        return handler;
    }

    /**
     * Hands the proxy a valid access token: the stored one, or a refreshed one when it is
     * about to expire. A failed refresh is the end of the sign-in.
     */
    @Bean
    OAuth2AuthorizedClientManager authorizedClientManager(ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientRepository authorizedClients) {
        DefaultOAuth2AuthorizedClientManager manager =
                new DefaultOAuth2AuthorizedClientManager(registrations, authorizedClients);
        // The default reads request.getParameter("scope"), which consumes a form body
        // before the proxy can forward it. No grant used here needs request attributes.
        manager.setContextAttributesMapper(request -> Map.of());
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
                .authorizationCode()
                .refreshToken()
                .build());
        return manager;
    }

    @Bean
    GrantedAuthoritiesMapper mfeRoles() {
        return new MfeRoles();
    }

    @Bean
    OAuth2AuthorizedClientRepository authorizedClientRepository() {
        return new HttpSessionOAuth2AuthorizedClientRepository();
    }

    private static AuthenticationEntryPoint entryPoint() {
        LinkedHashMap<RequestMatcher, AuthenticationEntryPoint> entryPoints = new LinkedHashMap<>();
        // htmx cannot follow a login redirect either: it is told to reload the page.
        entryPoints.put(new RequestHeaderRequestMatcher("HX-Request"), (request, response, failure) -> {
            response.setHeader("HX-Refresh", "true");
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
        });
        entryPoints.put(scriptCalls(), new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED));
        DelegatingAuthenticationEntryPoint delegating = new DelegatingAuthenticationEntryPoint(entryPoints);
        delegating.setDefaultEntryPoint(
                new LoginUrlAuthenticationEntryPoint("/oauth2/authorization/" + REGISTRATION_ID));
        return delegating;
    }

    private static RequestMatcher scriptCalls() {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        return new OrRequestMatcher(
                paths.matcher("/bff/**"),
                paths.matcher("/api/**"),
                paths.matcher("/mfe/**"));
    }
}
