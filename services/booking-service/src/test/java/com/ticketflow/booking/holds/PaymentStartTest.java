package com.ticketflow.booking.holds;

import static com.ticketflow.booking.holds.HoldFixtures.eventWithSeats;
import static com.ticketflow.booking.holds.HoldFixtures.stateOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ticketflow.booking.AbstractPostgresIntegrationTest;
import com.ticketflow.booking.PaymentStandIn;
import com.ticketflow.booking.expiry.ExpirySweeper;
import com.ticketflow.booking.payments.ServiceTokenClient;
import com.ticketflow.booking.security.BearerTokenFilter;
import com.ticketflow.booking.web.CorrelationIdFilter;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * {@code POST /api/v1/bookings/{id}/pay} (ADR-0006: HELD to PAYMENT_PENDING, rules R5 and R6) with the real filters,
 * a real database, and stand-ins for Identity and Payment.
 */
class PaymentStartTest extends AbstractPostgresIntegrationTest {

    private static final String CARD = "4242424242424242";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdFilter correlationIdFilter;

    @Autowired
    private BearerTokenFilter bearerTokenFilter;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private HoldService holds;

    @Autowired
    private ExpirySweeper sweeper;

    @Autowired
    private ServiceTokenClient tokens;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdFilter, bearerTokenFilter).build();
        PaymentStandIn.reset();
        // The application keeps one service token for several minutes; every test starts without it, so the tests
        // that look at the token request (or make the token request fail) do not depend on the order they run in.
        tokens.forget();
        // Other test classes leave running holds behind; the sweeper counts below must only see this test's.
        jdbc.update("UPDATE bookings SET status = 'EXPIRED' WHERE status IN ('HELD', 'PAYMENT_PENDING') "
                + "AND expires_at <= now()");
    }

    @AfterEach
    void cleanUp() {
        PaymentStandIn.reset();
    }

    // ---- helpers

    private BookingResponse hold(UUID user, UUID event, List<UUID> seats) {
        return holds.hold(user, UUID.randomUUID(), event, seats);
    }

    private ResultActions pay(UUID user, UUID booking, String json) throws Exception {
        var request = post("/api/v1/bookings/" + booking + "/pay")
                .header("Authorization", "Bearer " + tokenFor(user, "CUSTOMER"));
        if (json != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mockMvc.perform(request);
    }

    private ResultActions pay(UUID user, UUID booking) throws Exception {
        return pay(user, booking, "{\"testCard\":\"" + CARD + "\"}");
    }

    private String statusOf(UUID booking) {
        return jdbc.queryForObject("SELECT status FROM bookings WHERE booking_id = ?", String.class, booking);
    }

    private int attemptsOf(UUID booking) {
        return jdbc.queryForObject("SELECT payment_attempts FROM bookings WHERE booking_id = ?", Integer.class,
                booking);
    }

    /** Seconds from now to the deadline of the booking (database clock). */
    private double secondsLeft(UUID booking) {
        return jdbc.queryForObject("SELECT extract(epoch FROM expires_at - clock_timestamp()) FROM bookings "
                + "WHERE booking_id = ?", Double.class, booking);
    }

    private double seatSecondsLeft(UUID event, UUID seat) {
        return jdbc.queryForObject("SELECT extract(epoch FROM held_until - clock_timestamp()) FROM event_seats "
                + "WHERE event_id = ? AND seat_id = ?", Double.class, event, seat);
    }

    /** Moves the deadline of the booking and of its seats to now plus this interval (negative: already passed). */
    private void moveDeadline(UUID booking, String interval) {
        jdbc.update("UPDATE bookings SET expires_at = clock_timestamp() + ?::interval WHERE booking_id = ?",
                interval, booking);
        jdbc.update("UPDATE event_seats SET held_until = clock_timestamp() + ?::interval WHERE booking_id = ?",
                interval, booking);
    }

    // ---- the happy path

    @Test
    void payingMovesTheBookingToPaymentPendingAndCallsPaymentOnceWithTheRightKeyAndTokenAndBody() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        BookingResponse booking = hold(user, event, eventWithSeats(jdbc, event, 2));

        pay(user, booking.id())
                .andExpect(status().isAccepted())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.status").value("PAYMENT_PENDING"))
                .andExpect(jsonPath("$.id").value(booking.id().toString()));

        assertThat(statusOf(booking.id())).isEqualTo("PAYMENT_PENDING");
        assertThat(attemptsOf(booking.id())).isEqualTo(1);
        List<PaymentStandIn.Received> calls = PaymentStandIn.attempts();
        assertThat(calls).hasSize(1);
        assertThat(calls.get(0).idempotencyKey()).isEqualTo(booking.id() + ":1");
        assertThat(calls.get(0).authorization()).isEqualTo("Bearer " + PaymentStandIn.TOKEN);
        assertThat(calls.get(0).body()).contains("\"bookingId\":\"" + booking.id() + "\"")
                .contains("\"amountMinor\":10000").contains("\"currency\":\"UZS\"")
                .contains("\"testCard\":\"" + CARD + "\"");
        // The token was asked for the Payment service and the create scope only.
        assertThat(PaymentStandIn.tokenRequests()).isNotEmpty();
        assertThat(PaymentStandIn.tokenRequests().get(0).body()).contains("\"audience\":\"payment-service\"")
                .contains("\"scopes\":[\"payment.attempt.create\"]").contains("\"clientId\":\"booking-service\"");
    }

    @Test
    void aPaymentWithoutATestCardSendsNoCardAtAll() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        BookingResponse booking = hold(user, event, eventWithSeats(jdbc, event, 1));

        pay(user, booking.id(), null).andExpect(status().isAccepted());

        assertThat(PaymentStandIn.attempts()).hasSize(1);
        assertThat(PaymentStandIn.attempts().get(0).body()).doesNotContain("testCard");
    }

    @Test
    void theServiceTokenIsReusedForTheNextPayments() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        List<UUID> seats = eventWithSeats(jdbc, event, 2);
        BookingResponse first = hold(user, event, List.of(seats.get(0)));
        UUID other = UUID.randomUUID();
        BookingResponse second = hold(other, event, List.of(seats.get(1)));
        int before = PaymentStandIn.tokenRequests().size();

        pay(user, first.id()).andExpect(status().isAccepted());
        pay(other, second.id()).andExpect(status().isAccepted());

        assertThat(PaymentStandIn.tokenRequests().size() - before).isLessThanOrEqualTo(1);
        assertThat(PaymentStandIn.attempts()).hasSize(2);
    }

    // ---- R6: the grace period

    @Test
    void aHoldThatIsAboutToEndLastsTheGracePeriodFromTheMomentOfPayingForTheBookingAndItsSeats() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        List<UUID> seats = eventWithSeats(jdbc, event, 2);
        BookingResponse booking = hold(user, event, seats);
        moveDeadline(booking.id(), "10 seconds");

        pay(user, booking.id()).andExpect(status().isAccepted());

        assertThat(secondsLeft(booking.id())).isBetween(100.0, 120.0);
        for (UUID seat : seats) {
            assertThat(seatSecondsLeft(event, seat)).isBetween(100.0, 120.0);
        }
    }

    @Test
    void payingNeverShortensAHold() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        List<UUID> seats = eventWithSeats(jdbc, event, 1);
        BookingResponse booking = hold(user, event, seats);
        double before = secondsLeft(booking.id());
        assertThat(before).isGreaterThan(500.0);

        pay(user, booking.id()).andExpect(status().isAccepted());

        assertThat(secondsLeft(booking.id())).isGreaterThan(before - 5.0);
        assertThat(seatSecondsLeft(event, seats.get(0))).isGreaterThan(before - 5.0);
    }

    @Test
    void duringTheGraceThePaymentPendingBookingKeepsItsSeatsThroughLazyExpiryAndTheSweeper() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        List<UUID> seats = eventWithSeats(jdbc, event, 2);
        BookingResponse booking = hold(user, event, seats);
        moveDeadline(booking.id(), "1 second");
        pay(user, booking.id()).andExpect(status().isAccepted());
        // Wait past the old deadline: only the grace keeps the seats now.
        Thread.sleep(1500);

        assertThat(sweeper.sweep().expiredBookings()).isZero();
        assertThat(statusOf(booking.id())).isEqualTo("PAYMENT_PENDING");
        for (UUID seat : seats) {
            assertThat(stateOf(jdbc, event, seat)).isEqualTo("HELD");
        }
        // Lazy expiry: the seats still show as unavailable to everybody else.
        mockMvc.perform(get("/api/v1/events/" + event + "/availability"))
                .andExpect(jsonPath("$.unavailableSeatIds.length()").value(2));
        // A booking of somebody else cannot take them either.
        UUID other = UUID.randomUUID();
        org.junit.jupiter.api.Assertions.assertThrows(com.ticketflow.booking.web.ApiException.class,
                () -> holds.hold(other, UUID.randomUUID(), event, List.of(seats.get(0))));
        mockMvc.perform(get("/api/v1/bookings/" + booking.id())
                        .header("Authorization", "Bearer " + tokenFor(user, "CUSTOMER")))
                .andExpect(jsonPath("$.status").value("PAYMENT_PENDING"));
    }

    @Test
    void whenTheGraceEndsTheSweeperExpiresTheBookingAndReleasesTheSeatsAndTheReaderShowsExpiredBeforeThat()
            throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        List<UUID> seats = eventWithSeats(jdbc, event, 2);
        BookingResponse booking = hold(user, event, seats);
        pay(user, booking.id()).andExpect(status().isAccepted());
        moveDeadline(booking.id(), "-1 second");

        // The reader already says EXPIRED, whether or not the sweeper has run.
        mockMvc.perform(get("/api/v1/bookings/" + booking.id())
                        .header("Authorization", "Bearer " + tokenFor(user, "CUSTOMER")))
                .andExpect(jsonPath("$.status").value("EXPIRED"));
        assertThat(sweeper.sweep().expiredBookings()).isEqualTo(1);

        assertThat(statusOf(booking.id())).isEqualTo("EXPIRED");
        for (UUID seat : seats) {
            assertThat(stateOf(jdbc, event, seat)).isEqualTo("AVAILABLE");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = "
                + "'BookingExpired'", Integer.class, booking.id())).isEqualTo(1);
    }

    // ---- who may pay, and when

    @Test
    void aBookingOfSomebodyElseAndAnUnknownBookingAreBothNotFoundAndNothingChanges() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        BookingResponse booking = hold(owner, event, eventWithSeats(jdbc, event, 1));

        pay(UUID.randomUUID(), booking.id()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        pay(owner, UUID.randomUUID()).andExpect(status().isNotFound());

        assertThat(statusOf(booking.id())).isEqualTo("HELD");
        assertThat(attemptsOf(booking.id())).isZero();
        assertThat(PaymentStandIn.attempts()).isEmpty();
    }

    @Test
    void withoutATokenTheRequestIsRefused() throws Exception {
        mockMvc.perform(post("/api/v1/bookings/" + UUID.randomUUID() + "/pay"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void aBookingIdThatIsNotAUuidAndATestCardThatIsNotDigitsAreInvalidRequests() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        BookingResponse booking = hold(user, event, eventWithSeats(jdbc, event, 1));

        mockMvc.perform(post("/api/v1/bookings/nope/pay")
                        .header("Authorization", "Bearer " + tokenFor(user, "CUSTOMER")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        pay(user, booking.id(), "{\"testCard\":\"4242 4242\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("testCard"));

        assertThat(statusOf(booking.id())).isEqualTo("HELD");
        assertThat(PaymentStandIn.attempts()).isEmpty();
    }

    @Test
    void aSecondPayWhileOneIsRunningIsRefusedAndPaymentIsNotCalledAgain() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        BookingResponse booking = hold(user, event, eventWithSeats(jdbc, event, 1));
        pay(user, booking.id()).andExpect(status().isAccepted());

        pay(user, booking.id()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_IN_PROGRESS"));

        assertThat(attemptsOf(booking.id())).isEqualTo(1);
        assertThat(PaymentStandIn.attempts()).hasSize(1);
    }

    @Test
    void anExpiredAReleasedAndAConfirmedBookingCannotBePaid() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        List<UUID> seats = eventWithSeats(jdbc, event, 3);
        BookingResponse expired = hold(user, event, List.of(seats.get(0)));
        moveDeadline(expired.id(), "-1 second");
        UUID second = UUID.randomUUID();
        BookingResponse cancelled = hold(second, event, List.of(seats.get(1)));
        jdbc.update("UPDATE bookings SET status = 'CANCELLED' WHERE booking_id = ?", cancelled.id());
        UUID third = UUID.randomUUID();
        BookingResponse confirmed = hold(third, event, List.of(seats.get(2)));
        jdbc.update("UPDATE bookings SET status = 'CONFIRMED' WHERE booking_id = ?", confirmed.id());

        pay(user, expired.id()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BOOKING_NOT_ACTIVE"));
        pay(second, cancelled.id()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BOOKING_NOT_ACTIVE"));
        pay(third, confirmed.id()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BOOKING_ALREADY_CONFIRMED"));

        assertThat(PaymentStandIn.attempts()).isEmpty();
    }

    @Test
    void aBookingThatIsBeingPaidCannotBeReleasedAndBlocksANewHoldOfTheSameCustomerForTheSameEvent() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        List<UUID> seats = eventWithSeats(jdbc, event, 2);
        BookingResponse booking = hold(user, event, List.of(seats.get(0)));
        pay(user, booking.id()).andExpect(status().isAccepted());

        mockMvc.perform(post("/api/v1/bookings/" + booking.id() + "/release")
                        .header("Authorization", "Bearer " + tokenFor(user, "CUSTOMER")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BOOKING_NOT_ACTIVE"));
        org.junit.jupiter.api.Assertions.assertThrows(com.ticketflow.booking.web.ApiException.class,
                () -> holds.hold(user, UUID.randomUUID(), event, List.of(seats.get(1))));
        assertThat(statusOf(booking.id())).isEqualTo("PAYMENT_PENDING");
    }

    // ---- attempts

    @Test
    void aBookingThatUsedAllItsAttemptsCannotStartAnother() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        BookingResponse booking = hold(user, event, eventWithSeats(jdbc, event, 1));
        jdbc.update("UPDATE bookings SET payment_attempts = 3 WHERE booking_id = ?", booking.id());

        pay(user, booking.id()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_ATTEMPTS_EXHAUSTED"));

        assertThat(statusOf(booking.id())).isEqualTo("HELD");
        assertThat(attemptsOf(booking.id())).isEqualTo(3);
        assertThat(PaymentStandIn.attempts()).isEmpty();
    }

    @Test
    void theSecondAttemptUsesTheNextNumberInTheKey() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        BookingResponse booking = hold(user, event, eventWithSeats(jdbc, event, 1));
        // What a failed first payment will leave behind once the confirmation slice lands: HELD, one attempt used.
        jdbc.update("UPDATE bookings SET payment_attempts = 1 WHERE booking_id = ?", booking.id());

        pay(user, booking.id()).andExpect(status().isAccepted());

        assertThat(attemptsOf(booking.id())).isEqualTo(2);
        assertThat(PaymentStandIn.attempts().get(0).idempotencyKey()).isEqualTo(booking.id() + ":2");
    }

    // ---- Payment down (test obligation 5)

    @Test
    void whenPaymentRefusesTheCustomerGetsAnHonestAnswerAndTheHoldSimplyRunsOut() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        List<UUID> seats = eventWithSeats(jdbc, event, 2);
        BookingResponse booking = hold(user, event, seats);
        PaymentStandIn.answerPaymentsWith(503);

        pay(user, booking.id()).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PAYMENT_UNAVAILABLE"));

        // Nothing is stuck: the deadline that was set runs out and the normal expiry frees the seats.
        assertThat(statusOf(booking.id())).isEqualTo("PAYMENT_PENDING");
        moveDeadline(booking.id(), "-1 second");
        assertThat(sweeper.sweep().expiredBookings()).isEqualTo(1);
        assertThat(statusOf(booking.id())).isEqualTo("EXPIRED");
        for (UUID seat : seats) {
            assertThat(stateOf(jdbc, event, seat)).isEqualTo("AVAILABLE");
        }
    }

    @Test
    void whenIdentityRefusesTheTokenPaymentIsNotCalledAndTheAnswerIsPaymentUnavailable() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        BookingResponse booking = hold(user, event, eventWithSeats(jdbc, event, 1));
        PaymentStandIn.answerTokensWith(401);

        pay(user, booking.id()).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PAYMENT_UNAVAILABLE"));

        assertThat(PaymentStandIn.attempts()).isEmpty();
    }

    // ---- concurrency

    @Test
    void tenPaymentsOfTheSameBookingAtTheSameMomentStartExactlyOne() throws Exception {
        UUID user = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        BookingResponse booking = hold(user, event, eventWithSeats(jdbc, event, 2));

        ExecutorService pool = Executors.newFixedThreadPool(10);
        int accepted = 0;
        int refused = 0;
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Integer>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 10; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return pay(user, booking.id()).andReturn().getResponse().getStatus();
                }));
            }
            go.countDown();
            for (Future<Integer> result : results) {
                int code = result.get(30, TimeUnit.SECONDS);
                if (code == 202) {
                    accepted++;
                } else if (code == 409) {
                    refused++;
                }
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(accepted).isEqualTo(1);
        assertThat(refused).isEqualTo(9);
        assertThat(attemptsOf(booking.id())).isEqualTo(1);
        assertThat(PaymentStandIn.attempts()).hasSize(1);
    }
}
