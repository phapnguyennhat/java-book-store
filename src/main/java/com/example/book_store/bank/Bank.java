package com.example.book_store.bank;

import jakarta.persistence.*;
import lombok.Getter;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Reference data seeded by migration V10; read-only from the app. */
@Entity
@Table(name = "banks")
@Immutable
@Getter
class Bank {
    @Id
    private String code;
    @JdbcTypeCode(SqlTypes.CHAR) // CHAR(6) column
    private String bin;
    private String name;
    private String shortName;
    private String logo;
    private String swiftCode;
    private boolean transferSupported;
    private boolean lookupSupported;
}
