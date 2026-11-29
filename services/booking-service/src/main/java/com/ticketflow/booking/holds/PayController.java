package com.ticketflow.booking.holds;

import com.ticketflow.booking.security.BearerTokenFilter;
import com.ticketflow.booking.security.VerifiedToken;
import com.ticketflow.booking.web.ApiException;
import com.ticketflow.booking.web.CorrelationIdFilter;
import com.ticketflow.booking.web.FieldProblem;
import com.ticketflow.booking.web.InvalidRequestException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Starts the payment of the signed-in customer's own held booking (FR-7, ADR-0006). The answer is 202: the payment is
 * not decided yet, its result arrives as an event and the booking changes later. The customer reads the booking again
 * to see it. A booking of somebody else is a 404, like everywhere else.
 */
@RestController
class PayController {

    private static final Pattern TEST_CARD = Pattern.compile("[0-9]{12,19}");

    private final PaymentStartService payments;

    PayController(PaymentStartService payments) {
        this.payments = payments;
    }

    @PostMapping("/api/v1/bookings/{bookingId}/pay")
    ResponseEntity<BookingResponse> pay(HttpServletRequest request, @PathVariable String bookingId,
            @RequestBody(required = false) PayRequest body) {
        if (!(request.getAttribute(BearerTokenFilter.TOKEN_ATTRIBUTE) instanceof VerifiedToken token)) {
            throw ApiException.unauthenticated();
        }
        UUID id;
        try {
            id = UUID.fromString(bookingId);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException(List.of(new FieldProblem("bookingId", "must be a UUID")));
        }
        String card = body == null ? null : body.testCard();
        if (card != null && !TEST_CARD.matcher(card).matches()) {
            throw new InvalidRequestException(List.of(new FieldProblem("testCard", "must be 12 to 19 digits")));
        }
        BookingResponse booking = payments.start(token.userId(), id, card, MDC.get(CorrelationIdFilter.MDC_KEY));
        return ResponseEntity.status(HttpStatus.ACCEPTED).cacheControl(CacheControl.noStore()).body(booking);
    }
}
