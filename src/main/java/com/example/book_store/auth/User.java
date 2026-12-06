package com.example.book_store.auth;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.SQLRestriction;

import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "users")
// soft delete: every query (login, refresh, /me, signup's email check) skips deleted accounts
@SQLRestriction("deleted_at IS NULL")
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String fullName;
    private String email;
    private String passwordHash;
    private LocalDate dateOfBirth;
    @Enumerated(EnumType.STRING)
    private Sex sex;
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private Role role = Role.USER;
    private Instant emailVerifiedAt;
    @Column(insertable = false, updatable = false) // DB default
    private Instant createdAt;
    private Instant deletedAt;

    void changePasswordHash(String hash) {
        passwordHash = hash;
    }

    void updateProfile(String fullName, LocalDate dateOfBirth, Sex sex) {
        this.fullName = fullName;
        this.dateOfBirth = dateOfBirth;
        this.sex = sex;
    }

    void markDeleted() {
        deletedAt = Instant.now();
    }

    void markEmailVerified() {
        if (emailVerifiedAt == null) emailVerifiedAt = Instant.now();
    }
}
