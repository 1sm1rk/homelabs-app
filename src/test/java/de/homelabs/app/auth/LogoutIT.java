package de.homelabs.app.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import de.homelabs.app.testsupport.Logins;
import de.homelabs.app.testsupport.StubClientRegistrationRepository;
import de.homelabs.app.testsupport.TestDatabase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The end of the session, and where its tokens live. */
@SpringBootTest
@Import(StubClientRegistrationRepository.class)
class LogoutIT extends TestDatabase {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private OAuth2AuthorizedClientRepository authorizedClients;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void signingOutEndsTheSessionHereAndAtTheProvider() throws Exception {
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(post("/bff/logout").session(session)
                        .with(authentication(Logins.login("sub-1", "di.mueller")))
                        .with(csrf()))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", allOf(
                        startsWith("http://localhost:0/realms/homelabs/protocol/openid-connect/logout?"),
                        containsString("id_token_hint="),
                        containsString("post_logout_redirect_uri=http://localhost/"))));

        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void rejectsASignOutWithoutTheCsrfToken() throws Exception {
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(post("/bff/logout").session(session)
                        .with(authentication(Logins.login("sub-1", "di.mueller"))))
                .andExpect(status().isForbidden());

        assertThat(session.isInvalid()).isFalse();
    }

    @Test
    void keepsTheTokensOfALoginInTheSession() {
        assertThat(authorizedClients)
                .as("tokens must survive a restart together with the session, so they live in it")
                .isInstanceOf(HttpSessionOAuth2AuthorizedClientRepository.class);
    }
}
