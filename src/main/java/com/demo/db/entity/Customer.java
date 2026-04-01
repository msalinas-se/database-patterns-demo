package com.demo.db.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Customer entity — used for the N+1 problem demo.
 *
 * <p>The classic N+1 scenario: load 100 customers, then for each customer
 * load their accounts. Without eager loading or JOIN FETCH, this generates
 * 1 query for customers + N queries for accounts = N+1 total queries.
 *
 * <p>Fix options demonstrated:
 * <ol>
 *   <li>{@code @EntityGraph} — declarative fetch plan per query</li>
 *   <li>JPQL {@code JOIN FETCH} — explicit in the query string</li>
 *   <li>{@code @BatchSize} — Hibernate loads N accounts in batches of 30</li>
 * </ol>
 */
@Entity
@Table(name = "customers",
    indexes = @Index(name = "idx_customers_email", columnList = "email", unique = true))
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@NamedEntityGraph(
    name = "Customer.withAccounts",
    attributeNodes = @NamedAttributeNode("accounts")
)
public class Customer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, unique = true, length = 150)
    private String email;

    @Column(nullable = false, length = 20)
    private String tier;   // STANDARD | PREMIUM | PRIVATE_WEALTH

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /**
     * LAZY by default — the source of N+1 queries if accessed outside a transaction
     * or without an explicit fetch join.
     */
    @OneToMany(mappedBy = "customerId", fetch = FetchType.LAZY, cascade = CascadeType.ALL)
    @Builder.Default
    @ToString.Exclude
    private List<Account> accounts = new ArrayList<>();

    @PrePersist
    void prePersist() { createdAt = Instant.now(); }
}
