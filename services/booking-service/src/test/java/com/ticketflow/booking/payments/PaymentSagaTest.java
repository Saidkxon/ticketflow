package com.ticketflow.booking.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ticketflow.booking.AbstractPostgresIntegrationTest;
import com.ticketflow.booking.PaymentStandIn;
import com.ticketflow.booking.expiry.ExpirySweeper;
import com.ticketflow.booking.security.BearerTokenFilter;
import com.ticketflow.booking.web.CorrelationIdFilter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.AbstractMessageListenerContainer;
import org.springframework.amqp.core.MessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * The payment steps of the saga (ADR-0006) against a real PostgreSQL: the confirmation transaction (R1, R2), a failed
 * payment (R3), a payment that is too late or cannot be confirmed and is refunded (R4, R5), duplicates, a confirmation
 * that races the sweeper, and a payment that is tried again. Bookings are set up
 * with plain SQL, so the tests do not depend on the code that takes holds.
 */
class PaymentSagaTest extends AbstractPostgresIntegrationTest {

    private static final long PRICE = 5000;

    @Autowired
    private PaymentEventProcessor processor;

    @Autowired
    private ExpirySweeper sweeper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdFilter correlationIdFilter;

    @Autowired
    private BearerTokenFilter bearerTokenFilter;

    @Autowired
    private ServiceTokenClient tokens;

    @Autowired
    private RabbitTemplate rabbit;

    @Autowired
    private AmqpAdmin admin;

    @Autowired
    private ProcessedEvents processed;

    @Autowired
    private PaymentEventHandler handler;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private RabbitListenerEndpointRegistry listeners;

    private MockMvc mockMvc;

    /** A booking set up by SQL: its ID, event, customer, seats and the payment that belongs to it. */
    private record Scenario(UUID bookingId, UUID eventId, UUID userId, List<UUID> seats, UUID paymentId) {
        long total() {
            return PRICE * seats.size();
        }
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdFilter, bearerTokenFilter).build();
        PaymentStandIn.reset();
        tokens.forget();
        // Other test classes leave running holds behind; a sweep in this class must only see this test's bookings.
        jdbc.update("UPDATE bookings SET status = 'EXPIRED' WHERE status IN ('HELD', 'PAYMENT_PENDING') "
                + "AND expires_at <= now()");
    }

    @AfterEach
    void cleanUp() {
        PaymentStandIn.reset();
    }

    // ---- helpers

    /**
     * A booking with this status and attempt count, holding {@code seatCount} seats until now plus {@code deadline}
     * (a negative interval is a deadline that has passed). A booking that is HELD or PAYMENT_PENDING really holds its
     * seats; an EXPIRED or CANCELLED one does not.
     */
    private Scenario booking(String status, int attempts, String deadline, int seatCount) {
        UUID event = UUID.randomUUID();
        UUID booking = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        jdbc.update("INSERT INTO event_inventory (event_id, layout_version, currency, total_seats) "
                + "VALUES (?, 1, 'UZS', ?)", event, seatCount);
        List<UUID> seats = new ArrayList<>();
        for (int i = 1; i <= seatCount; i++) {
            UUID seat = UUID.randomUUID();
            seats.add(seat);
            jdbc.update("INSERT INTO event_seats (event_id, seat_id, section_name, row_label, seat_number, tier_name, "
                    + "price_minor) VALUES (?, ?, 'Hall', 'A', ?, 'Standard', ?)", event, seat, i, PRICE);
        }
        jdbc.update("INSERT INTO bookings (booking_id, event_id, user_id, status, currency, total_minor, expires_at, "
                + "payment_attempts) VALUES (?, ?, ?, ?, 'UZS', ?, clock_timestamp() + ?::interval, ?)",
                booking, event, user, status, PRICE * seatCount, deadline, attempts);
        for (UUID seat : seats) {
            jdbc.update("INSERT INTO booking_seats (booking_id, event_id, seat_id, price_minor) VALUES (?, ?, ?, ?)",
                    booking, event, seat, PRICE);
            if (status.equals("HELD") || status.equals("PAYMENT_PENDING")) {
                jdbc.update("UPDATE event_seats SET state = 'HELD', booking_id = ?, "
                        + "held_until = clock_timestamp() + ?::interval WHERE event_id = ? AND seat_id = ?",
                        booking, deadline, event, seat);
            }
        }
        return new Scenario(booking, event, user, seats, UUID.randomUUID());
    }

    private PaymentEvent event(PaymentEventKind kind, Scenario s, int attempt, String reason) {
        return new PaymentEvent(UUID.randomUUID(), kind, s.paymentId(), s.bookingId(), attempt, s.total(), "UZS",
                reason);
    }

    private PaymentEvent succeeded(Scenario s) {
        return event(PaymentEventKind.PAYMENT_SUCCEEDED, s, 1, null);
    }

    private PaymentEvent failed(Scenario s, int attempt) {
        return event(PaymentEventKind.PAYMENT_FAILED, s, attempt, "card_declined");
    }

    private String statusOf(Scenario s) {
        return jdbc.queryForObject("SELECT status FROM bookings WHERE booking_id = ?", String.class, s.bookingId());
    }

    private String seatState(Scenario s, UUID seat) {
        return jdbc.queryForObject("SELECT state FROM event_seats WHERE event_id = ? AND seat_id = ?", String.class,
                s.eventId(), seat);
    }

    private void assertSeats(Scenario s, String state) {
        for (UUID seat : s.seats()) {
            assertThat(seatState(s, seat)).isEqualTo(state);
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

    private int recorded(UUID eventId) {
        return jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE consumer = ? AND event_id = ?",
                Integer.class, PaymentEventProcessor.CONSUMER, eventId);
    }

    // ---- PaymentSucceeded: the confirmation transaction

    @Test
    void aSuccessSellsAllSeatsConfirmsTheBookingAndWritesOneBookingConfirmed() {
        Scenario s = booking("PAYMENT_PENDING", 1, "2 minutes", 3);
        PaymentEvent event = succeeded(s);

        assertThat(processor.process(event)).isTrue();

        assertThat(statusOf(s)).isEqualTo("CONFIRMED");
        assertSeats(s, "SOLD");
        // A sold seat keeps its booking and has no deadline (the database check says the same).
        assertThat(jdbc.queryForObject("SELECT count(*) FROM event_seats WHERE event_id = ? AND booking_id = ? "
                + "AND held_until IS NULL", Integer.class, s.eventId(), s.bookingId())).isEqualTo(3);
        assertThat(outboxCount(s, "BookingConfirmed")).isEqualTo(1);
        String payload = outboxPayload(s, "BookingConfirmed");
        assertThat(JsonPath.<String>read(payload, "$.eventType")).isEqualTo("BookingConfirmed");
        assertThat(JsonPath.<String>read(payload, "$.aggregateId")).isEqualTo(s.bookingId().toString());
        assertThat(JsonPath.<String>read(payload, "$.data.userId")).isEqualTo(s.userId().toString());
        assertThat(JsonPath.<String>read(payload, "$.data.paymentId")).isEqualTo(s.paymentId().toString());
        assertThat(JsonPath.<Integer>read(payload, "$.data.totalMinor")).isEqualTo(15_000);
        assertThat(JsonPath.<String>read(payload, "$.data.currency")).isEqualTo("UZS");
        assertThat(JsonPath.<List<Object>>read(payload, "$.data.seats")).hasSize(3);
        assertThat(JsonPath.<String>read(payload, "$.data.seats[0].section")).isEqualTo("Hall");
        assertThat(JsonPath.<Integer>read(payload, "$.data.seats[0].priceMinor")).isEqualTo(5_000);
        // The envelope id is the outbox row id, which the consumers use to recognize duplicates (ADR-0009).
        assertThat(jdbc.queryForObject("SELECT id FROM outbox_events WHERE aggregate_id = ? AND event_type = "
                + "'BookingConfirmed'", UUID.class, s.bookingId())).isEqualTo(UUID.fromString(
                        JsonPath.read(payload, "$.eventId")));
    }

    @Test
    void theSameEventTwiceAndAnotherEventForTheSamePaymentConfirmOnce() {
        Scenario s = booking("PAYMENT_PENDING", 1, "2 minutes", 2);
        PaymentEvent event = succeeded(s);

        assertThat(processor.process(event)).isTrue();
        assertThat(processor.process(event)).isFalse();
        // A different message about the same payment: the booking is CONFIRMED already, so nothing more happens.
        assertThat(processor.process(succeeded(s))).isTrue();

        assertThat(statusOf(s)).isEqualTo("CONFIRMED");
        assertThat(outboxCount(s, "BookingConfirmed")).isEqualTo(1);
        assertSeats(s, "SOLD");
    }

    @Test
    void aSuccessIsConfirmedAfterTheDeadlineWhenNobodyTookTheSeatsAndTheSweeperHasNotRunYet() {
        Scenario s = booking("PAYMENT_PENDING", 1, "-5 seconds", 2);

        processor.process(succeeded(s));

        assertThat(statusOf(s)).isEqualTo("CONFIRMED");
        assertSeats(s, "SOLD");
        assertThat(sweeper.sweep().expiredBookings()).isZero();
        assertThat(statusOf(s)).isEqualTo("CONFIRMED");
    }

    @Test
    void ifOneSeatWasTakenBySomebodyElseNothingIsSoldTheBookingExpiresAndTheMoneyGoesBack() {
        Scenario s = booking("PAYMENT_PENDING", 1, "-5 seconds", 3);
        // The deadline passed and another customer took one seat (lazy expiry): the seat row now names them.
        UUID other = UUID.randomUUID();
        jdbc.update("UPDATE event_seats SET booking_id = ?, held_until = now() + interval '10 minutes' "
                + "WHERE event_id = ? AND seat_id = ?", other, s.eventId(), s.seats().get(1));
        PaymentEvent event = succeeded(s);

        assertThat(processor.process(event)).isTrue();

        assertThat(statusOf(s)).isEqualTo("EXPIRED");
        // Nothing was sold. The two seats that were still ours are free again; the seat of the other customer is theirs.
        assertThat(seatState(s, s.seats().get(0))).isEqualTo("AVAILABLE");
        assertThat(seatState(s, s.seats().get(2))).isEqualTo("AVAILABLE");
        assertThat(seatState(s, s.seats().get(1))).isEqualTo("HELD");
        assertThat(jdbc.queryForObject("SELECT booking_id FROM event_seats WHERE event_id = ? AND seat_id = ?",
                UUID.class, s.eventId(), s.seats().get(1))).isEqualTo(other);
        assertThat(outboxCount(s, "BookingConfirmed")).isZero();
        assertThat(outboxCount(s, "BookingExpired")).isEqualTo(1);
        assertThat(outboxCount(s, "RefundRequested")).isEqualTo(1);
        String refund = outboxPayload(s, "RefundRequested");
        assertThat(JsonPath.<String>read(refund, "$.data.reason")).isEqualTo("seats_unavailable");
        assertThat(JsonPath.<String>read(refund, "$.data.paymentId")).isEqualTo(s.paymentId().toString());
        assertThat(JsonPath.<String>read(refund, "$.data.bookingId")).isEqualTo(s.bookingId().toString());
        assertThat(recorded(event.eventId())).isEqualTo(1);
    }

    @Test
    void aLateSuccessForAnExpiredOrCancelledBookingSellsNothingAndRequestsTheRefund() {
        for (String state : List.of("EXPIRED", "CANCELLED")) {
            Scenario s = booking(state, 1, "-1 minute", 2);
            PaymentEvent event = succeeded(s);

            assertThat(processor.process(event)).isTrue();

            assertThat(statusOf(s)).isEqualTo(state);
            assertSeats(s, "AVAILABLE");
            assertThat(outboxCount(s, "BookingConfirmed")).isZero();
            assertThat(outboxCount(s, "RefundRequested")).isEqualTo(1);
            // The booking already ended before; nothing else is announced.
            assertThat(outboxCount(s, "BookingExpired")).isZero();
            assertThat(JsonPath.<String>read(outboxPayload(s, "RefundRequested"), "$.data.reason"))
                    .isEqualTo(state.equals("EXPIRED") ? "booking_expired" : "booking_cancelled");
            assertThat(recorded(event.eventId())).isEqualTo(1);
        }
    }

    @Test
    void aTimeoutThatTurnsOutToBeASuccessAfterTheHoldEndedIsRefundedAndTheNewHolderKeepsTheSeats() {
        // Attempt 1 timed out at Payment (R5: unknown outcome, the booking stays PAYMENT_PENDING). The grace ran out,
        // the sweeper expired the booking, and another customer took a seat. Then Payment learns that the card was charged.
        Scenario s = booking("PAYMENT_PENDING", 1, "-1 second", 2);
        assertThat(sweeper.sweep().expiredBookings()).isGreaterThanOrEqualTo(1);
        assertThat(statusOf(s)).isEqualTo("EXPIRED");
        UUID newHolder = UUID.randomUUID();
        jdbc.update("UPDATE event_seats SET state = 'HELD', booking_id = ?, held_until = now() + interval '10 minutes' "
                + "WHERE event_id = ? AND seat_id = ?", newHolder, s.eventId(), s.seats().get(0));

        processor.process(succeeded(s));

        assertThat(statusOf(s)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT booking_id FROM event_seats WHERE event_id = ? AND seat_id = ?",
                UUID.class, s.eventId(), s.seats().get(0))).isEqualTo(newHolder);
        assertThat(outboxCount(s, "BookingConfirmed")).isZero();
        assertThat(outboxCount(s, "RefundRequested")).isEqualTo(1);
        assertThat(JsonPath.<String>read(outboxPayload(s, "RefundRequested"), "$.data.reason"))
                .isEqualTo("booking_expired");
    }

    @Test
    void theSameLateSuccessDeliveredTwiceRequestsTheRefundOnce() {
        Scenario s = booking("EXPIRED", 1, "-1 minute", 1);
        PaymentEvent event = succeeded(s);

        assertThat(processor.process(event)).isTrue();
        assertThat(processor.process(event)).isFalse();

        assertThat(outboxCount(s, "RefundRequested")).isEqualTo(1);
    }

    @Test
    void aSuccessWhileNoPaymentIsRunningChangesNothingAndIsNotRecorded() {
        Scenario s = booking("HELD", 1, "2 minutes", 2);
        PaymentEvent event = succeeded(s);

        assertThatThrownBy(() -> processor.process(event)).isInstanceOf(PaymentCannotBeAppliedException.class)
                .hasMessageContaining("HELD");

        assertThat(statusOf(s)).isEqualTo("HELD");
        assertSeats(s, "HELD");
        assertThat(outboxCount(s, "RefundRequested")).isZero();
        assertThat(recorded(event.eventId())).isZero();
    }

    @Test
    void aSuccessForAnotherAmountChangesNothing() {
        Scenario s = booking("PAYMENT_PENDING", 1, "2 minutes", 2);
        PaymentEvent wrong = new PaymentEvent(UUID.randomUUID(), PaymentEventKind.PAYMENT_SUCCEEDED, s.paymentId(),
                s.bookingId(), 1, s.total() - 1, "UZS", null);

        assertThatThrownBy(() -> processor.process(wrong)).isInstanceOf(PaymentCannotBeAppliedException.class)
                .hasMessageContaining("different amount");

        assertThat(statusOf(s)).isEqualTo("PAYMENT_PENDING");
        assertSeats(s, "HELD");
    }

    @Test
    void aSuccessForABookingThatBookingDoesNotKnowIsNotedAndIgnored() {
        PaymentEvent event = new PaymentEvent(UUID.randomUUID(), PaymentEventKind.PAYMENT_SUCCEEDED,
                UUID.randomUUID(), UUID.randomUUID(), 1, 5_000, "UZS", null);

        assertThat(processor.process(event)).isTrue();

        assertThat(recorded(event.eventId())).isEqualTo(1);
    }

    // ---- PaymentFailed

    @Test
    void aFailureWithAttemptsLeftAndAValidHoldReturnsTheBookingToHeldAndKeepsTheSeats() {
        Scenario s = booking("PAYMENT_PENDING", 1, "2 minutes", 2);

        processor.process(failed(s, 1));

        assertThat(statusOf(s)).isEqualTo("HELD");
        assertSeats(s, "HELD");
        assertThat(outboxCount(s, "BookingExpired")).isZero();
    }

    @Test
    void theLastFailedAttemptExpiresTheBookingReleasesTheSeatsAndAnnouncesIt() {
        Scenario s = booking("PAYMENT_PENDING", 3, "2 minutes", 2);

        processor.process(failed(s, 3));

        assertThat(statusOf(s)).isEqualTo("EXPIRED");
        assertSeats(s, "AVAILABLE");
        assertThat(outboxCount(s, "BookingExpired")).isEqualTo(1);
        assertThat(JsonPath.<String>read(outboxPayload(s, "BookingExpired"), "$.data.userId"))
                .isEqualTo(s.userId().toString());
    }

    @Test
    void aFailureAfterTheDeadlineExpiresTheBookingEvenWhenAttemptsAreLeft() {
        Scenario s = booking("PAYMENT_PENDING", 1, "-5 seconds", 2);

        processor.process(failed(s, 1));

        assertThat(statusOf(s)).isEqualTo("EXPIRED");
        assertSeats(s, "AVAILABLE");
        assertThat(outboxCount(s, "BookingExpired")).isEqualTo(1);
    }

    @Test
    void aFailureOfAnAttemptThatIsNotTheCurrentOneChangesNothing() {
        Scenario s = booking("PAYMENT_PENDING", 2, "2 minutes", 2);

        processor.process(failed(s, 1));

        assertThat(statusOf(s)).isEqualTo("PAYMENT_PENDING");
        assertSeats(s, "HELD");
    }

    @Test
    void aFailureForABookingThatIsNotWaitingForAPaymentChangesNothing() {
        for (String state : List.of("HELD", "CONFIRMED", "EXPIRED", "CANCELLED")) {
            Scenario s = booking(state, 1, "2 minutes", 1);

            processor.process(failed(s, 1));

            assertThat(statusOf(s)).isEqualTo(state);
        }
    }

    @Test
    void aFailureDeliveredTwiceChangesTheBookingOnce() {
        Scenario s = booking("PAYMENT_PENDING", 3, "2 minutes", 2);
        PaymentEvent event = failed(s, 3);

        assertThat(processor.process(event)).isTrue();
        assertThat(processor.process(event)).isFalse();

        assertThat(outboxCount(s, "BookingExpired")).isEqualTo(1);
    }

    @Test
    void aRefundResultIsOnlyNotedForNow() {
        Scenario s = booking("EXPIRED", 1, "-1 minute", 1);

        assertThat(processor.process(event(PaymentEventKind.REFUND_SUCCEEDED, s, 1, "booking_expired"))).isTrue();

        assertThat(statusOf(s)).isEqualTo("EXPIRED");
    }

    // ---- a payment that is tried again

    @Test
    void afterAFailedPaymentTheCustomerPaysAgainWithTheNextAttemptAndTheSecondOneConfirms() throws Exception {
        Scenario s = booking("PAYMENT_PENDING", 1, "2 minutes", 2);
        processor.process(failed(s, 1));
        assertThat(statusOf(s)).isEqualTo("HELD");

        mockMvc.perform(post("/api/v1/bookings/" + s.bookingId() + "/pay")
                        .header("Authorization", "Bearer " + tokenFor(s.userId(), "CUSTOMER")))
                .andExpect(status().isAccepted());

        assertThat(statusOf(s)).isEqualTo("PAYMENT_PENDING");
        assertThat(PaymentStandIn.attempts()).hasSize(1);
        assertThat(PaymentStandIn.attempts().get(0).idempotencyKey()).isEqualTo(s.bookingId() + ":2");
        // The first attempt failed, so a success for the second one confirms; a failure of the first (redelivered
        // under another message ID) is not the current attempt and does nothing.
        processor.process(failed(s, 1));
        assertThat(statusOf(s)).isEqualTo("PAYMENT_PENDING");
        processor.process(succeeded(s));
        assertThat(statusOf(s)).isEqualTo("CONFIRMED");
        assertSeats(s, "SOLD");
    }

    // ---- confirmation against expiry at the same moment

    @Test
    void aConfirmationAndTheSweeperAtTheSameMomentLeaveAllOrNothingSoldAndALateSuccessIsRefunded() throws Exception {
        int confirmed = 0;
        int expired = 0;
        for (int round = 0; round < 15; round++) {
            Scenario s = booking("PAYMENT_PENDING", 1, "-1 second", 3);
            PaymentEvent event = succeeded(s);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch go = new CountDownLatch(1);
                Future<?> confirm = pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return processor.process(event);
                });
                Future<?> sweep = pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return sweeper.sweep();
                });
                ready.await();
                go.countDown();
                confirm.get(30, TimeUnit.SECONDS);
                sweep.get(30, TimeUnit.SECONDS);

                // Whoever took the booking row first decided; the other one saw the result. Never a mix.
                if ("CONFIRMED".equals(statusOf(s))) {
                    confirmed++;
                    assertSeats(s, "SOLD");
                    assertThat(outboxCount(s, "BookingExpired")).isZero();
                    assertThat(outboxCount(s, "RefundRequested")).isZero();
                    assertThat(outboxCount(s, "BookingConfirmed")).isEqualTo(1);
                } else {
                    expired++;
                    assertThat(statusOf(s)).isEqualTo("EXPIRED");
                    assertSeats(s, "AVAILABLE");
                    assertThat(outboxCount(s, "BookingExpired")).isEqualTo(1);
                    assertThat(outboxCount(s, "BookingConfirmed")).isZero();
                    // The money of the late payment goes back.
                    assertThat(outboxCount(s, "RefundRequested")).isEqualTo(1);
                }
            } finally {
                pool.shutdownNow();
            }
        }
        assertThat(confirmed + expired).isEqualTo(15);
    }

    // ---- cancel after confirmation (R7) and a crash before the commit (R8)

    @Test
    void aConfirmedBookingRemembersItsPaymentAndTheCustomerCanCancelItOnce() throws Exception {
        Scenario s = booking("PAYMENT_PENDING", 1, "2 minutes", 2);
        PaymentEvent success = succeeded(s);
        assertThat(processor.process(success)).isTrue();
        assertThat(jdbc.queryForObject("SELECT payment_id FROM bookings WHERE booking_id = ?", UUID.class,
                s.bookingId())).isEqualTo(s.paymentId());

        mockMvc.perform(post("/api/v1/bookings/" + s.bookingId() + "/cancel")
                        .header("Authorization", "Bearer " + tokenFor(s.userId(), "CUSTOMER")))
                .andExpect(status().isOk());

        assertThat(statusOf(s)).isEqualTo("CANCELLED");
        assertSeats(s, "AVAILABLE");
        assertThat(outboxCount(s, "BookingCancelled")).isEqualTo(1);
        assertThat(outboxCount(s, "RefundRequested")).isEqualTo(1);
        assertThat(JsonPath.<String>read(outboxPayload(s, "RefundRequested"), "$.data.paymentId"))
                .isEqualTo(s.paymentId().toString());

        // The same success delivered again (test obligation 8) is recognized and changes nothing.
        assertThat(processor.process(success)).isFalse();
        assertThat(statusOf(s)).isEqualTo("CANCELLED");
        assertSeats(s, "AVAILABLE");
        assertThat(outboxCount(s, "BookingCancelled")).isEqualTo(1);
        assertThat(outboxCount(s, "RefundRequested")).isEqualTo(1);
        // The result of the refund is only noted: the booking stays as it is.
        assertThat(processor.process(event(PaymentEventKind.REFUND_SUCCEEDED, s, 1, "booking_cancelled"))).isTrue();
        assertThat(statusOf(s)).isEqualTo("CANCELLED");
    }

    /** Stands for the service being killed after it did the work of an event and before the database committed. */
    private static final class SimulatedCrash extends RuntimeException {
        SimulatedCrash() {
            super("the service was killed before the commit");
        }
    }

    @Test
    void aCrashAfterTheWorkButBeforeTheCommitLeavesNothingAndTheRedeliveredEventCompletesTheFlow() {
        Scenario s = booking("PAYMENT_PENDING", 1, "2 minutes", 2);
        PaymentEvent event = succeeded(s);

        // The same steps as the processor (record the event, apply it), but the process "dies" before the commit.
        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> {
            processed.markProcessed(PaymentEventProcessor.CONSUMER, event.eventId(), event.kind().eventType());
            handler.handle(event);
            throw new SimulatedCrash();
        })).isInstanceOf(SimulatedCrash.class);

        assertThat(statusOf(s)).isEqualTo("PAYMENT_PENDING");
        assertSeats(s, "HELD");
        assertThat(recorded(event.eventId())).isZero();
        assertThat(outboxCount(s, "BookingConfirmed")).isZero();

        // The broker delivers the event again to the restarted service: the flow completes, once.
        assertThat(processor.process(event)).isTrue();
        assertThat(statusOf(s)).isEqualTo("CONFIRMED");
        assertSeats(s, "SOLD");
        assertThat(recorded(event.eventId())).isEqualTo(1);
        assertThat(outboxCount(s, "BookingConfirmed")).isEqualTo(1);
    }

    @Test
    void anEventThatArrivesWhileTheConsumerIsStoppedWaitsInTheQueueAndIsAppliedAfterTheRestart() {
        assertThat(eventually(30, () -> {
            QueueInformation info = admin.getQueueInfo(PaymentEventKind.PAYMENT_SUCCEEDED.queue());
            return info != null && info.getConsumerCount() >= 1;
        })).isTrue();
        List<MessageListenerContainer> mine = new ArrayList<>();
        for (MessageListenerContainer container : listeners.getListenerContainers()) {
            if (container instanceof AbstractMessageListenerContainer c
                    && List.of(c.getQueueNames()).contains(PaymentEventKind.PAYMENT_SUCCEEDED.queue())) {
                mine.add(container);
            }
        }
        assertThat(mine).isNotEmpty();
        Scenario s = booking("PAYMENT_PENDING", 1, "2 minutes", 2);
        UUID eventId = UUID.randomUUID();
        String body = "{\"eventId\":\"" + eventId + "\",\"eventType\":\"PaymentSucceeded\",\"eventVersion\":1,"
                + "\"occurredAt\":\"2026-11-29T10:00:00Z\",\"producer\":\"payment-service\",\"correlationId\":null,"
                + "\"aggregateId\":\"" + s.paymentId() + "\",\"data\":{\"paymentId\":\"" + s.paymentId() + "\","
                + "\"bookingId\":\"" + s.bookingId() + "\",\"attemptNumber\":1,\"amountMinor\":" + s.total()
                + ",\"currency\":\"UZS\"}}";
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setMessageId(eventId.toString());

        mine.forEach(MessageListenerContainer::stop);
        try {
            rabbit.send("ticketflow.events", PaymentEventKind.PAYMENT_SUCCEEDED.routingKey(),
                    new Message(body.getBytes(StandardCharsets.UTF_8), properties));
            // Nobody is listening: the message waits in the queue and the booking has not changed.
            assertThat(eventually(10, () -> {
                QueueInformation info = admin.getQueueInfo(PaymentEventKind.PAYMENT_SUCCEEDED.queue());
                return info != null && info.getMessageCount() >= 1;
            })).isTrue();
            assertThat(statusOf(s)).isEqualTo("PAYMENT_PENDING");
        } finally {
            mine.forEach(MessageListenerContainer::start);
        }

        assertThat(eventually(30, () -> "CONFIRMED".equals(statusOf(s)))).isTrue();
        assertSeats(s, "SOLD");
        assertThat(outboxCount(s, "BookingConfirmed")).isEqualTo(1);
    }

    // ---- through the broker

    @Test
    void aPaymentSucceededMessageFromTheBrokerConfirmsTheBooking() {
        // A message sent before the consumer is connected would have nowhere to go (the template is "mandatory").
        assertThat(eventually(30, () -> {
            QueueInformation info = admin.getQueueInfo(PaymentEventKind.PAYMENT_SUCCEEDED.queue());
            return info != null && info.getConsumerCount() >= 1;
        })).isTrue();
        Scenario s = booking("PAYMENT_PENDING", 1, "2 minutes", 2);
        UUID eventId = UUID.randomUUID();
        String body = "{\"eventId\":\"" + eventId + "\",\"eventType\":\"PaymentSucceeded\",\"eventVersion\":1,"
                + "\"occurredAt\":\"2026-11-29T10:00:00Z\",\"producer\":\"payment-service\",\"correlationId\":null,"
                + "\"aggregateId\":\"" + s.paymentId() + "\",\"data\":{\"paymentId\":\"" + s.paymentId() + "\","
                + "\"bookingId\":\"" + s.bookingId() + "\",\"attemptNumber\":1,\"amountMinor\":" + s.total()
                + ",\"currency\":\"UZS\"}}";
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setMessageId(eventId.toString());

        rabbit.send("ticketflow.events", PaymentEventKind.PAYMENT_SUCCEEDED.routingKey(),
                new Message(body.getBytes(StandardCharsets.UTF_8), properties));

        assertThat(eventually(30, () -> "CONFIRMED".equals(statusOf(s)))).isTrue();
        assertSeats(s, "SOLD");
        assertThat(outboxCount(s, "BookingConfirmed")).isEqualTo(1);
    }

    private static boolean eventually(int seconds, BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            try {
                if (condition.getAsBoolean()) {
                    return true;
                }
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }
}
