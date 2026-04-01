package com.demo.db.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Bank account — the primary entity used across all locking pattern demos.
 *
 * <p><b>Optimistic Locking:</b> The {@code @Version} field enables Hibernate's
 * optimistic locking. On every UPDATE, Hibernate adds {@code WHERE version = ?}
 * to the SQL. If another transaction already incremented the version, the UPDATE
 * affects 0 rows → Hibernate throws {@link org.springframework.orm.ObjectOptimisticLockingFailureException}.
 *
 * <p>The version column is managed entirely by Hibernate. Application code never
 * reads or writes it directly.
 *
 * <p><b>Pessimistic Locking:</b> {@code EntityManager.find(..., LockModeType.PESSIMISTIC_WRITE)}
 * issues {@code SELECT ... FOR UPDATE}, blocking other transactions from acquiring
 * a write lock on the same row until this transaction commits or rolls back.
 */
@Entity
@Table(name = "accounts",
    indexes = {
        @Index(name = "idx_accounts_customer_id", columnList = "customer_id"),
        @Index(name = "idx_accounts_status",      columnList = "status")
    })
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "customer_id", nullable = false)
    private Long customerId;

    @Column(name = "account_number", unique = true, nullable = false, length = 20)
    private String accountNumber;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal balance;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "daily_withdrawal_limit", precision = 19, scale = 2)
    private BigDecimal dailyWithdrawalLimit;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * Optimistic locking version counter.
     * Hibernate increments this on every UPDATE.
     * Concurrent update loser gets OptimisticLockingFailureException.
     */
    @Version
    @Column(nullable = false)
    private Long version;

    @PrePersist
    void prePersist() {
        createdAt = Instant.now();
        updatedAt = Instant.now();
        if (currency == null) currency = "USD";
        if (status == null)   status = Status.ACTIVE;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now();
    }

    public enum Status { ACTIVE, FROZEN, CLOSED }
}
