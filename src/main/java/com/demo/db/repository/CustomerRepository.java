package com.demo.db.repository;

import com.demo.db.entity.Customer;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, Long> {

    /**
     * N+1 PROBLEM — fetches customers, then Hibernate fires one extra query
     * per customer to load their accounts (LAZY). With 100 customers: 101 queries.
     *
     * <p>Used in {@link com.demo.db.nplusone.NPlusOneDemoService} to demonstrate
     * the problem before showing the fixes.
     */
    @Query("SELECT c FROM Customer c")
    List<Customer> findAllWithoutFetch();

    /**
     * N+1 FIX 1 — JOIN FETCH: single SQL JOIN loads customers + accounts in one query.
     * Hibernate generates: SELECT c.*, a.* FROM customers c LEFT JOIN accounts a ON ...
     */
    @Query("SELECT DISTINCT c FROM Customer c LEFT JOIN FETCH c.accounts")
    List<Customer> findAllWithAccountsJoinFetch();

    /**
     * N+1 FIX 2 — @EntityGraph: declarative fetch plan, same effect as JOIN FETCH
     * but reusable across repository methods without modifying the JPQL.
     */
    @EntityGraph(attributePaths = {"accounts"})
    @Query("SELECT c FROM Customer c")
    List<Customer> findAllWithAccountsEntityGraph();
}
