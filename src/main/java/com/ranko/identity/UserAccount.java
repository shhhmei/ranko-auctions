package com.ranko.identity;

import com.ranko.shared.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A person on the platform. Artists and bidders are the same table with a role,
 * because an artist bidding on someone else's work is normal and shouldn't need
 * a second account.
 */
@Entity
@Table(name = "users")
public class UserAccount {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "email", nullable = false, length = 320)
    private String email;

    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 32)
    private UserRole role;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** For Hibernate only. */
    protected UserAccount() {}

    public UserAccount(String email, String displayName, UserRole role) {
        this.id = Ids.newId();
        this.email = Objects.requireNonNull(email, "email").trim();
        this.displayName = Objects.requireNonNull(displayName, "displayName").trim();
        this.role = Objects.requireNonNull(role, "role");
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getDisplayName() {
        return displayName;
    }

    public UserRole getRole() {
        return role;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    // Identity-based equality. Safe here only because the ID is assigned in the
    // constructor rather than generated on flush — see Ids.
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UserAccount other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }

    @Override
    public String toString() {
        return "UserAccount[id=%s, email=%s, role=%s]".formatted(id, email, role);
    }
}
