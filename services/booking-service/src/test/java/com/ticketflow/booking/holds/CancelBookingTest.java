package com.ticketflow.booking.holds;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ticketflow.booking.AbstractPostgresIntegrationTest;
import com.ticketflow.booking.security.BearerTokenFilter;
import com.ticketflow.booking.web.CorrelationIdFilter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Cancelling a confirmed booking (ADR-0006 rule R7, FR-9; test obligation 8) against a real PostgreSQL: the seats are
 * free again, {@code BookingCancelled} and {@code RefundRequested} are written once, and repeating or racing the request
 * changes nothing more. Bookings are set up with plain SQL, so the tests do not depend on the code that takes holds.
 */
class CancelBookingTest extends AbstractPostgresIntegrationTest {

    private static final long PRICE = 5000;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdFilter correlationIdFilter;

    @Autowired
    private BearerTokenFilter bearerTokenFilter;

    private MockMvc mockMvc;

    /** A booking set up by SQL: its ID, event, customer, seats and its payment (null when it has none). */
    private record Scenario(UUID bookingId, UUID eventId, UUID userId, List<UUID> seats, UUID paymentId) {
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdFilter, bearerTokenFilter).build();
        // Other test classes leave running holds behind; this class does not sweep, but keeps the table tidy.
        jdbc.update("UPDATE bookings SET status = 'EXPIRED' WHERE status IN ('HELD', 'PAYMENT_PENDING') "
                + "AND expires_at <= now()");
    }

    // ---- helpers

    /**
     * A booking with this status holding {@code seatCount} seats: SOLD for a CONFIRMED booking, HELD for a HELD or
     * PAYMENT_PENDING one, AVAILABLE otherwise. A confirmed booking has a payment ID when {@code withPayment} is true.
     */
    private Scenario booking(String status, int seatCount, boolean withPayment) {
        UUID event = UUID.randomUUID();
        UUID booking = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        UUID payment = withPayment ? UUID.randomUUID() : null;
        jdbc.update("INSERT INTO event_inventory (event_id, layout_version, currency, total_seats) "
                + "VALUES (?, 1, 'UZS', ?)", event, seatCount);
        jdbc.update("INSERT INTO bookings (booking_id, event_id, user_id, status, currency, total_minor, expires_at, "
                + "payment_id) VALUES (?, ?, ?, ?, 'UZS', ?, clock_timestamp() + interval '10 minutes', ?)",
                booking, event, user, status, PRICE * seatCount, payment);
        List<UUID> seats = new ArrayList<>();
        for (int i = 1; i <= seatCount; i++) {
            UUID seat = UUID.randomUUID();
            seats.add(seat);
            jdbc.update("INSERT INTO event_seats (event_id, seat_id, section_name, row_label, seat_number, tier_name, "
                    + "price_minor) VALUES (?, ?, 'Hall', 'A', ?, 'Standard', ?)", event, seat, i, PRICE);
            jdbc.update("INSERT INTO booking_seats (booking_id, event_id, seat_id, price_minor) VALUES (?, ?, ?, ?)",
                    booking, event, seat, PRICE);
            if (status.equals("CONFIRMED")) {
                jdbc.update("UPDATE event_seats SET state = 'SOLD', booking_id = ? WHERE event_id = ? AND seat_id = ?",
                        booking, event, seat);
            } else if (status.equals("HELD") || status.equals("PAYMENT_PENDING")) {
                jdbc.update("UPDATE event_seats SET state = 'HELD', booking_id = ?, "
                        + "held_until = clock_timestamp() + interval '10 minutes' WHERE event_id = ? AND seat_id = ?",
                        booking, event, seat);
            }
        }
        return new Scenario(booking, event, user, seats, payment);
    }

    private ResultActions cancel(UUID user, UUID bookingId) throws Exception {
        return mockMvc.perform(post("/api/v1/bookings/" + bookingId + "/cancel")
                .header("Authorization", "Bearer " + tokenFor(user, "CUSTOMER")));
    }

    private String statusOf(Scenario s) {
        return jdbc.queryForObject("SELECT status FROM bookings WHERE booking_id = ?", String.class, s.bookingId());
    }

    private void assertSeats(Scenario s, String state) {
        for (UUID seat : s.seats()) {
            assertThat(jdbc.queryForObject("SELECT state FROM event_seats WHERE event_id = ? AND seat_id = ?",
                    String.class, s.eventId(), seat)).isEqualTo(state);
        }
    }

    private int outboxCount(Scenario s, String type) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = ?",
                Integer.class, s.bookingId(), type);
    }

    private String outboxPayload(Scenario s, String type) {
        return jdbc.queryForObject("SELECT CAST(payload AS text) FROM outbox_events WHERE aggregate_id = ? "
                + "AND event_type = ?", String.class, s.bookingId(), type);
    }

    // ---- the cancellation

    @Test
    void theCustomerCancelsAConfirmedBookingItsSeatsAreFreeAndTwoMessagesAreWritten() throws Exception {
        Scenario s = booking("CONFIRMED", 3, true);

        cancel(s.userId(), s.bookingId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(s.bookingId().toString()))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.seats.length()").value(3));

        assertThat(statusOf(s)).isEqualTo("CANCELLED");
        assertSeats(s, "AVAILABLE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM event_seats WHERE event_id = ? AND booking_id IS NOT NULL",
                Integer.class, s.eventId())).isZero();
        assertThat(outboxCount(s, "BookingCancelled")).isEqualTo(1);
        assertThat(outboxCount(s, "RefundRequested")).isEqualTo(1);
        String cancelled = outboxPayload(s, "BookingCancelled");
        assertThat(JsonPath.<String>read(cancelled, "$.data.paymentId")).isEqualTo(s.paymentId().toString());
        assertThat(JsonPath.<String>read(cancelled, "$.data.userId")).isEqualTo(s.userId().toString());
        assertThat(JsonPath.<Integer>read(cancelled, "$.data.totalMinor")).isEqualTo(15_000);
        assertThat(JsonPath.<List<Object>>read(cancelled, "$.data.seats")).hasSize(3);
        assertThat(JsonPath.<String>read(cancelled, "$.correlationId")).isNotNull();
        String refund = outboxPayload(s, "RefundRequested");
        assertThat(JsonPath.<String>read(refund, "$.data.paymentId")).isEqualTo(s.paymentId().toString());
        assertThat(JsonPath.<String>read(refund, "$.data.bookingId")).isEqualTo(s.bookingId().toString());
        assertThat(JsonPath.<String>read(refund, "$.data.reason")).isEqualTo("booking_cancelled");
    }

    @Test
    void cancellingTwiceAnswersTheSameBookingAndAsksForTheRefundOnce() throws Exception {
        Scenario s = booking("CONFIRMED", 2, true);

        cancel(s.userId(), s.bookingId()).andExpect(status().isOk());
        cancel(s.userId(), s.bookingId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(outboxCount(s, "BookingCancelled")).isEqualTo(1);
        assertThat(outboxCount(s, "RefundRequested")).isEqualTo(1);
    }

    @Test
    void twoCancellationsAtTheSameMomentCancelOnceAndAskForTheRefundOnce() throws Exception {
        for (int round = 0; round < 10; round++) {
            Scenario s = booking("CONFIRMED", 2, true);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch go = new CountDownLatch(1);
                List<Future<Integer>> answers = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    answers.add(pool.submit(() -> {
                        ready.countDown();
                        go.await();
                        return cancel(s.userId(), s.bookingId()).andReturn().getResponse().getStatus();
                    }));
                }
                ready.await();
                go.countDown();
                for (Future<Integer> answer : answers) {
                    assertThat(answer.get(30, TimeUnit.SECONDS)).isEqualTo(200);
                }
            } finally {
                pool.shutdownNow();
            }
            assertThat(statusOf(s)).isEqualTo("CANCELLED");
            assertSeats(s, "AVAILABLE");
            assertThat(outboxCount(s, "BookingCancelled")).isEqualTo(1);
            assertThat(outboxCount(s, "RefundRequested")).isEqualTo(1);
        }
    }

    @Test
    void aBookingOfSomebodyElseAnUnknownOneAndABadIdAreRefusedAndNothingChanges() throws Exception {
        Scenario s = booking("CONFIRMED", 1, true);

        cancel(UUID.randomUUID(), s.bookingId()).andExpect(status().isNotFound());
        cancel(s.userId(), UUID.randomUUID()).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/bookings/not-a-uuid/cancel")
                .header("Authorization", "Bearer " + tokenFor(s.userId(), "CUSTOMER")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/bookings/" + s.bookingId() + "/cancel")).andExpect(status().isUnauthorized());

        assertThat(statusOf(s)).isEqualTo("CONFIRMED");
        assertSeats(s, "SOLD");
        assertThat(outboxCount(s, "BookingCancelled")).isZero();
        assertThat(outboxCount(s, "RefundRequested")).isZero();
    }

    @Test
    void aBookingThatIsNotConfirmedCannotBeCancelledThisWay() throws Exception {
        for (String state : List.of("HELD", "PAYMENT_PENDING", "EXPIRED")) {
            Scenario s = booking(state, 1, false);

            cancel(s.userId(), s.bookingId()).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("BOOKING_NOT_CONFIRMED"));

            assertThat(statusOf(s)).isEqualTo(state);
            assertThat(outboxCount(s, "BookingCancelled")).isZero();
            assertThat(outboxCount(s, "RefundRequested")).isZero();
        }
        // A hold that was released is CANCELLED but was never paid: nothing to cancel, nothing to refund.
        Scenario released = booking("CANCELLED", 1, false);
        cancel(released.userId(), released.bookingId()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BOOKING_NOT_CONFIRMED"));
        assertThat(outboxCount(released, "RefundRequested")).isZero();
    }

    @Test
    void aConfirmedBookingWithoutAPaymentIsNotCancelledSoNoMoneyIsKept() throws Exception {
        Scenario s = booking("CONFIRMED", 2, false);

        cancel(s.userId(), s.bookingId()).andExpect(status().is5xxServerError());

        assertThat(statusOf(s)).isEqualTo("CONFIRMED");
        assertSeats(s, "SOLD");
        assertThat(outboxCount(s, "BookingCancelled")).isZero();
        assertThat(outboxCount(s, "RefundRequested")).isZero();
    }

    @Test
    void aSeatThatIsNotSoldAnymoreStopsTheCancellationAndChangesNothing() throws Exception {
        Scenario s = booking("CONFIRMED", 2, true);
        // Should never happen: one seat of a confirmed booking is not SOLD. The cancellation must not do half.
        jdbc.update("UPDATE event_seats SET state = 'AVAILABLE', booking_id = NULL WHERE event_id = ? AND seat_id = ?",
                s.eventId(), s.seats().get(0));

        cancel(s.userId(), s.bookingId()).andExpect(status().is5xxServerError());

        assertThat(statusOf(s)).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("SELECT state FROM event_seats WHERE event_id = ? AND seat_id = ?",
                String.class, s.eventId(), s.seats().get(1))).isEqualTo("SOLD");
        assertThat(outboxCount(s, "RefundRequested")).isZero();
    }

    @Test
    void theMigrationFindsThePaymentOfABookingThatWasConfirmedBefore() {
        Scenario s = booking("CONFIRMED", 1, false);
        UUID payment = UUID.randomUUID();
        UUID message = UUID.randomUUID();
        jdbc.update("INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, payload) "
                + "VALUES (?, 'Booking', ?, 'BookingConfirmed', ?::jsonb)", message, s.bookingId(),
                "{\"data\":{\"paymentId\":\"" + payment + "\"}}");

        // The same statement that V9__booking_payment_id.sql runs for the bookings that exist when it is applied.
        jdbc.update("UPDATE bookings b SET payment_id = (o.payload -> 'data' ->> 'paymentId')::uuid "
                + "FROM outbox_events o WHERE o.aggregate_id = b.booking_id AND o.event_type = 'BookingConfirmed' "
                + "AND b.payment_id IS NULL AND b.booking_id = ?", s.bookingId());

        assertThat(jdbc.queryForObject("SELECT payment_id FROM bookings WHERE booking_id = ?", UUID.class,
                s.bookingId())).isEqualTo(payment);
    }
}
