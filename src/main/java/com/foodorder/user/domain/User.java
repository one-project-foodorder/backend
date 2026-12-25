package com.foodorder.user.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "users")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(nullable = false, length = 30)
    private String nickname;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserRole role;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deactivated_at")
    private Instant deactivatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected User() {}

    // The application service must normalize/validate inputs and hash the password before calling.
    // Public registration cannot choose OWNER or ADMIN.
    public static User registerCustomer(String normalizedEmail, String passwordHash, String nickname, Instant now) {
        User user = new User();
        user.email = Objects.requireNonNull(normalizedEmail);
        user.passwordHash = Objects.requireNonNull(passwordHash);
        user.nickname = Objects.requireNonNull(nickname);
        user.role = UserRole.CUSTOMER;
        user.active = true;
        user.createdAt = Objects.requireNonNull(now);
        user.updatedAt = now;
        return user;
    }

    public void changeNickname(String nickname, Instant now) {
        this.nickname = Objects.requireNonNull(nickname);
        this.updatedAt = Objects.requireNonNull(now);
    }

    public Long getId() { return id; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getNickname() { return nickname; }
    public UserRole getRole() { return role; }
    public boolean isActive() { return active; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getDeactivatedAt() { return deactivatedAt; }
    public long getVersion() { return version; }
}
