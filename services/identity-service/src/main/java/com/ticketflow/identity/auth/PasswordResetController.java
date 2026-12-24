package com.ticketflow.identity.auth;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /api/v1/auth/password-reset-request and POST /api/v1/auth/password-reset-confirm
 * (contracts/identity.openapi.yaml, ADR-0016).
 */
@RestController
@RequestMapping("/api/v1/auth")
public class PasswordResetController {

    private final PasswordResetService resets;

    public PasswordResetController(PasswordResetService resets) {
        this.resets = resets;
    }

    /** Always 202, whether or not the email has an account (ADR-0016). */
    @PostMapping("/password-reset-request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void requestReset(@RequestBody PasswordResetRequestRequest request) {
        resets.requestReset(request.email());
    }

    @PostMapping("/password-reset-confirm")
    @ResponseStatus(HttpStatus.OK)
    public void confirmReset(@RequestBody PasswordResetConfirmRequest request) {
        resets.confirmReset(request);
    }
}
