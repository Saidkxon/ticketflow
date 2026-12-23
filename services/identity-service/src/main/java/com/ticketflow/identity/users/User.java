package com.ticketflow.identity.users;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/** A user account (table "users"). The password is stored only as a hash (ADR-0004). */
@Entity
@Table(name = "users")
public class User {

    @Id
    private UUID id;

    /** Stored in lower case, so one email is one account whatever letter case the person types. */
    @Column(nullable = false)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** When the person ticked the privacy-policy checkbox on the registration form (UX pass PR 35). */
    @Column(name = "privacy_accepted_at", nullable = false, updatable = false)
    private Instant privacyAcceptedAt;

    /** Null until first saved; the database column then starts at 0 (optimistic locking). */
    @Version
    private Long version;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "role", nullable = false)
    @Enumerated(EnumType.STRING)
    private Set<Role> roles = EnumSet.noneOf(Role.class);

    protected User() {
        // for JPA
    }

    public User(UUID id, String email, String passwordHash, String displayName, Set<Role> roles) {
        this.id = id;
        this.email = email;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
        this.createdAt = Instant.now();
        this.privacyAcceptedAt = this.createdAt;
        this.roles = EnumSet.noneOf(Role.class);
        this.roles.addAll(roles);
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getDisplayName() {
        return displayName;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getPrivacyAcceptedAt() {
        return privacyAcceptedAt;
    }

    /** Replaces the stored hash (ADR-0016: a successful password reset). Callers hash the new password first. */
    public void changePassword(String newPasswordHash) {
        this.passwordHash = newPasswordHash;
    }

    /** Replaces all roles. Callers decide the rules (for example, that CUSTOMER stays). */
    public void replaceRoles(Set<Role> newRoles) {
        this.roles.clear();
        this.roles.addAll(newRoles);
    }

    public Set<Role> getRoles() {
        return Collections.unmodifiableSet(roles);
    }
}
