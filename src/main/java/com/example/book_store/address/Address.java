package com.example.book_store.address;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "addresses")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
class Address {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long userId;
    private String recipientName;
    private String phone;
    private String address;
    private String detail;
    private double lat;
    private double lng;
    // the PostGIS `location` column is generated from lat/lng by the database, so it is not mapped
    private boolean isDefault;
    @Column(insertable = false, updatable = false) // DB default
    private Instant createdAt;
}
