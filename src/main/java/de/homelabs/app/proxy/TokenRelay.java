package de.homelabs.app.proxy;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.stereotype.Component;

import de.homelabs.app.auth.SecurityConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/** The session's access token for a call to a service, refreshed when it has expired. */
@Component
class TokenRelay {

    private static final Logger LOG = LoggerFactory.getLogger(TokenRelay.class);

    private final OAuth2AuthorizedClientManager authorizedClients;

    TokenRelay(OAuth2AuthorizedClientManager authorizedClients) {
        this.authorizedClients = authorizedClients;
    }

    /** Empty when the sign-in is over; the session is then already ended. */
    Optional<String> accessToken(Authentication authentication, HttpServletRequest request,
            HttpServletResponse response) {
        try {
            OAuth2AuthorizedClient client = authorizedClients.authorize(OAuth2AuthorizeRequest
                    .withClientRegistrationId(SecurityConfiguration.REGISTRATION_ID)
                    .principal(authentication)
                    .attribute(HttpServletRequest.class.getName(), request)
                    .attribute(HttpServletResponse.class.getName(), response)
                    .build());
            if (client != null) {
                return Optional.of(client.getAccessToken().getTokenValue());
            }
        } catch (OAuth2AuthorizationException e) {
            LOG.info("Token refresh for {} failed: {}", authentication.getName(), e.getError().getErrorCode());
        }
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        return Optional.empty();
    }
}
