package com.ticketflow.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.identity.AbstractPostgresIntegrationTest;
import com.ticketflow.identity.web.CorrelationIdFilter;
import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Forgot password (ADR-0016): the request endpoint never reveals whether an email has an account, a valid token
 * changes the password and signs out every other session, and an invalid, used or expired token all give the same
 * answer.
 */
class PasswordResetTest extends AbstractPostgresIntegrationTest {

    private static final String PASSWORD = "correct horse battery";
    private static final String NEW_PASSWORD = "new correct horse battery";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdFilter correlationIdFilter;

    @Autowired
    @Qualifier("springSecurityFilterChain")
    private Filter securityFilterChain;

    @Autowired
    private JdbcClient jdbc;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdFilter, securityFilterChain)
                .build();
    }

    @Test
    void aKnownAndAnUnknownEmailGetTheSameAnswer() throws Exception {
        String email = registerNewUser();

        String known = mockMvc.perform(requestReset(email))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String unknown = mockMvc.perform(requestReset(uniqueEmail()))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        assertThat(known).isEqualTo(unknown);
    }

    @Test
    void aRequestForAKnownEmailWritesATokenAndAnOutboxEvent() throws Exception {
        String email = registerNewUser();

        mockMvc.perform(requestReset(email)).andExpect(status().isAccepted());

        assertThat(countTokensForEmail(email)).isEqualTo(1);
        assertThat(countResetEventsForEmail(email)).isEqualTo(1);
        // No email address or name anywhere in the event payload (contracts/events/README.md).
        assertThat(jdbc.sql("""
                        SELECT o.payload::text FROM outbox_events o JOIN users u ON u.id = o.aggregate_id
                        WHERE o.event_type = 'PasswordResetRequested' AND lower(u.email) = lower(:email)
                        """)
                .param("email", email)
                .query(String.class).single()).doesNotContain(email).doesNotContain("Test User");
    }

    @Test
    void aRequestForAnUnknownEmailWritesNothing() throws Exception {
        // There is no user to join on for an email with no account, so this compares the shared tables' totals
        // before and after instead of asserting they are empty (other tests in this class leave rows behind too).
        int tokensBefore = totalTokenCount();
        int eventsBefore = totalOutboxEventCount();

        mockMvc.perform(requestReset(uniqueEmail())).andExpect(status().isAccepted());

        assertThat(totalTokenCount()).isEqualTo(tokensBefore);
        assertThat(totalOutboxEventCount()).isEqualTo(eventsBefore);
    }

    @Test
    void confirmingWithTheIssuedTokenChangesThePasswordAndSignsOutEverySession() throws Exception {
        String email = registerNewUser();
        MvcResult loginResult = mockMvc.perform(loginRequest(email, PASSWORD)).andExpect(status().isOk()).andReturn();
        String refreshCookie = loginResult.getResponse().getCookie("refresh_token").getValue();
        String token = issueTokenFor(email);

        mockMvc.perform(confirmReset(token, NEW_PASSWORD)).andExpect(status().isOk());

        // The old password no longer works, the new one does.
        mockMvc.perform(loginRequest(email, PASSWORD)).andExpect(status().isUnauthorized());
        mockMvc.perform(loginRequest(email, NEW_PASSWORD)).andExpect(status().isOk());
        // The refresh token from before the reset is revoked (every other session signed out, ADR-0016).
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header("X-TicketFlow-Client", "web")
                        .header("Origin", "http://localhost:18090")
                        .cookie(new Cookie("refresh_token", refreshCookie)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void theTokenCanBeUsedOnlyOnce() throws Exception {
        String email = registerNewUser();
        String token = issueTokenFor(email);

        mockMvc.perform(confirmReset(token, NEW_PASSWORD)).andExpect(status().isOk());

        mockMvc.perform(confirmReset(token, "another new password"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_OR_EXPIRED_RESET_TOKEN"));
    }

    @Test
    void anUnknownTokenGetsTheSameAnswerAsAUsedOne() throws Exception {
        String unknown = mockMvc.perform(confirmReset("not-a-real-token", NEW_PASSWORD))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_OR_EXPIRED_RESET_TOKEN"))
                .andReturn().getResponse().getContentAsString();

        String email = registerNewUser();
        String token = issueTokenFor(email);
        mockMvc.perform(confirmReset(token, NEW_PASSWORD)).andExpect(status().isOk());
        String used = mockMvc.perform(confirmReset(token, "another new password"))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();

        assertThat(withoutCorrelationId(unknown)).isEqualTo(withoutCorrelationId(used));
    }

    @Test
    void anInvalidNewPasswordIsRejectedBeforeTheTokenIsConsumed() throws Exception {
        String email = registerNewUser();
        String token = issueTokenFor(email);

        mockMvc.perform(confirmReset(token, "short"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.errors[?(@.field=='newPassword')]").exists());

        // The token still works: a rejected password did not burn it.
        mockMvc.perform(confirmReset(token, NEW_PASSWORD)).andExpect(status().isOk());
    }

    private String registerNewUser() throws Exception {
        String email = uniqueEmail();
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                                + "\",\"displayName\":\"Test User\",\"privacyAccepted\":true}"))
                .andExpect(status().isCreated());
        return email;
    }

    private static MockHttpServletRequestBuilder loginRequest(String email, String password) {
        return post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
    }

    private static MockHttpServletRequestBuilder requestReset(String email) {
        return post("/api/v1/auth/password-reset-request")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\"}");
    }

    private static MockHttpServletRequestBuilder confirmReset(String token, String newPassword) {
        return post("/api/v1/auth/password-reset-confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + newPassword + "\"}");
    }

    /** Requests a reset for this email and reads the plaintext token back out of the database, as the mail would carry it. */
    private String issueTokenFor(String email) throws Exception {
        mockMvc.perform(requestReset(email)).andExpect(status().isAccepted());
        String payload = jdbc.sql("""
                        SELECT o.payload::text FROM outbox_events o
                        JOIN users u ON u.id = o.aggregate_id
                        WHERE o.event_type = 'PasswordResetRequested' AND lower(u.email) = lower(:email)
                        ORDER BY o.created_at DESC LIMIT 1
                        """)
                .param("email", email)
                .query(String.class)
                .single();
        String resetUrl = com.jayway.jsonpath.JsonPath.read(payload, "$.data.resetUrl");
        return resetUrl.substring(resetUrl.indexOf("token=") + "token=".length());
    }

    private int countTokensForEmail(String email) {
        return jdbc.sql("""
                        SELECT count(*) FROM password_reset_tokens t JOIN users u ON u.id = t.user_id
                        WHERE lower(u.email) = lower(:email)
                        """)
                .param("email", email)
                .query(Integer.class)
                .single();
    }

    private int countResetEventsForEmail(String email) {
        return jdbc.sql("""
                        SELECT count(*) FROM outbox_events o JOIN users u ON u.id = o.aggregate_id
                        WHERE o.event_type = 'PasswordResetRequested' AND lower(u.email) = lower(:email)
                        """)
                .param("email", email)
                .query(Integer.class)
                .single();
    }

    private int totalTokenCount() {
        return jdbc.sql("SELECT count(*) FROM password_reset_tokens").query(Integer.class).single();
    }

    private int totalOutboxEventCount() {
        return jdbc.sql("SELECT count(*) FROM outbox_events").query(Integer.class).single();
    }

    private static String withoutCorrelationId(String problemJson) {
        return problemJson.replaceAll("\"correlationId\":\"[^\"]*\",?", "").replace(",}", "}");
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }
}
