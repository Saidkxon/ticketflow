package com.ticketflow.identity.users;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.identity.AbstractPostgresIntegrationTest;
import com.ticketflow.identity.tokens.AccessTokenService;
import com.ticketflow.identity.tokens.ServiceTokenService;
import com.ticketflow.identity.web.CorrelationIdFilter;
import jakarta.servlet.Filter;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * GET /internal/v1/users/{id}/contact through the whole application (PR 26): Notification, with a service token that
 * carries the scope, learns the email address and the name of a user. Everything else is refused with a plain answer,
 * and the token is checked before the database is asked, so nobody learns which user IDs exist.
 */
class ContactEndpointTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdFilter correlationIdFilter;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter securityFilterChain;

    @Autowired
    private ServiceTokenService serviceTokens;

    @Autowired
    private AccessTokenService accessTokens;

    @Autowired
    private UserRepository users;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdFilter, securityFilterChain)
                .build();
    }

    private User newUser() {
        UUID id = UUID.randomUUID();
        return users.save(new User(id, "contact-" + id + "@example.com", "{noop}not-used", "Contact Person",
                Set.of(Role.CUSTOMER)));
    }

    private String contactToken(String scope) {
        return serviceTokens.issue("notification-service", TEST_NOTIFICATION_SECRET, "identity-service",
                Set.of(scope)).value();
    }

    private ResultActions lookup(Object userId, String authorization) throws Exception {
        var request = get("/internal/v1/users/" + userId + "/contact");
        if (authorization != null) {
            request = request.header("Authorization", authorization);
        }
        return mockMvc.perform(request);
    }

    @Test
    void aServiceWithTheContactScopeLearnsTheEmailAndTheNameAndTheAnswerIsNeverCached() throws Exception {
        User user = newUser();

        lookup(user.getId(), "Bearer " + contactToken("user.contact.read"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.userId").value(user.getId().toString()))
                .andExpect(jsonPath("$.email").value(user.getEmail()))
                .andExpect(jsonPath("$.displayName").value("Contact Person"))
                // Nothing else about the account.
                .andExpect(content().string(not(containsString("password"))))
                .andExpect(content().string(not(containsString("roles"))));
    }

    @Test
    void noTokenAndABadTokenAreTheSameUnauthenticatedAnswer() throws Exception {
        User user = newUser();

        lookup(user.getId(), null).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        lookup(user.getId(), "Bearer not-a-token").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        lookup(user.getId(), "Basic abc").andExpect(status().isUnauthorized());
    }

    @Test
    void aUsersAccessTokenIsNotAServiceToken() throws Exception {
        User user = newUser();
        String userToken = accessTokens.issue(user).value();

        lookup(user.getId(), "Bearer " + userToken).andExpect(status().isUnauthorized());
    }

    @Test
    void aServiceTokenForAnotherServiceIsRefused() throws Exception {
        User user = newUser();
        String forPayment = serviceTokens.issue("booking-service", TEST_CLIENT_SECRET, "payment-service",
                Set.of("payment.attempt.create")).value();

        lookup(user.getId(), "Bearer " + forPayment).andExpect(status().isUnauthorized());
    }

    @Test
    void aValidTokenWithoutTheContactScopeIsForbidden() throws Exception {
        User user = newUser();

        lookup(user.getId(), "Bearer " + contactToken("user.audit.read")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void anUnknownUserIs404AndABadIdIs400OnlyWithAGoodToken() throws Exception {
        String token = "Bearer " + contactToken("user.contact.read");

        lookup(UUID.randomUUID(), token).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        lookup("not-a-uuid", token).andExpect(status().isBadRequest());
        // Without a token nothing is learned about which users exist.
        lookup(UUID.randomUUID(), null).andExpect(status().isUnauthorized());
    }

    @Test
    void otherInternalPathsStayClosed() throws Exception {
        User user = newUser();
        String token = "Bearer " + contactToken("user.contact.read");

        mockMvc.perform(get("/internal/v1/users/" + user.getId()).header("Authorization", token))
                .andExpect(status().is4xxClientError());
        assertThat(mockMvc.perform(get("/internal/v1/users").header("Authorization", token)).andReturn()
                .getResponse().getStatus()).isIn(401, 403, 404);
    }
}
