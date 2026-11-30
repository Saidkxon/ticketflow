package com.ticketflow.identity.users;

import com.ticketflow.identity.tokens.InvalidAccessTokenException;
import com.ticketflow.identity.tokens.ServiceToken;
import com.ticketflow.identity.tokens.ServiceTokenVerifier;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /internal/v1/users/{userId}/contact (contracts/identity.internal.openapi.yaml): the email address and the name of
 * one user, for a service that must write to them. Only Notification asks for it today (ADR-0004, Part D; ADR-0006: the
 * events carry no personal data, so the service that sends a message asks Identity at that moment).
 *
 * <p>The gateway does not route {@code /internal}. The security chain lets the request through because the credential
 * is the service token in the header, and this controller is where it is checked: no valid token is a 401, a valid token
 * without the scope {@value #SCOPE} is a 403 (a token for another purpose), and a user that does not exist is a 404.
 * The check happens before the database is asked, so nobody learns which user IDs exist without the right token.
 * The email address is personal data: it is never logged, and the answer is never cached.
 */
@RestController
@RequestMapping("/internal/v1/users")
public class ContactController {

    static final String SCOPE = "user.contact.read";

    private static final Logger log = LoggerFactory.getLogger(ContactController.class);
    private static final String PREFIX = "Bearer ";

    private final ServiceTokenVerifier verifier;
    private final UserRepository users;

    public ContactController(ServiceTokenVerifier verifier, UserRepository users) {
        this.verifier = verifier;
        this.users = users;
    }

    @GetMapping("/{userId}/contact")
    @Transactional(readOnly = true)
    public ResponseEntity<ContactResponse> contact(@PathVariable UUID userId,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        ServiceToken token = verified(authorization);
        if (!token.allows(SCOPE)) {
            log.warn("contact lookup refused: the token of {} has no {} scope", token.caller(), SCOPE);
            throw new ServiceScopeMissingException();
        }
        ContactResponse contact = users.findById(userId).map(ContactResponse::from)
                .orElseThrow(UserNotFoundException::new);
        log.info("contact of user {} given to {}", userId, token.caller());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(contact);
    }

    private ServiceToken verified(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            log.warn("contact lookup refused: no service token");
            throw new ServiceTokenRequiredException();
        }
        try {
            return verifier.verify(authorization.substring(PREFIX.length()).trim());
        } catch (InvalidAccessTokenException e) {
            // Security event (ADR-0004): no token and no reason in the log line.
            log.warn("contact lookup refused: service token rejected");
            throw new ServiceTokenRequiredException();
        }
    }
}
