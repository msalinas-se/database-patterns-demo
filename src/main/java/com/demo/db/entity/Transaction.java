package com.demo.db.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Transaction record — appended when a debit or credit occurs on an Account.
 * Used in the locking demos: concurrent transfers write Transaction rows
 * while updating Account balances.
 */
@Entity
@Table(name = "transactions",
    indexes = {
        @Index(name = "idx_txn_account_id",   columnList = "account_id"),
        @Index(name = "idx_txn_reference_id", columnList = "reference_id"),
        @Index(name = "idx_txn_created_at",   columnList = "created_at")
    })
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Transaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Type type;   // DEBIT | CREDIT

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal balanceAfter;

    /**
     * External idempotency key — prevents double-posting if the caller retries.
     * Unique constraint enforces exactly-once semantics per reference.
     */
    @Column(name = "reference_id", unique = true, nullable = false, length = 64)
    private String referenceId;

    @Column(length = 200)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void prePersist() { createdAt = Instant.now(); }

    public enum Type { DEBIT, CREDIT }
}
