package com.demo.db.repository;

import com.demo.db.entity.Transaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, Long> {

    Optional<Transaction> findByReferenceId(String referenceId);

    List<Transaction> findByAccountIdOrderByCreatedAtDesc(Long accountId);

    @Query("SELECT t FROM Transaction t WHERE t.accountId = :accountId AND t.createdAt >= :since ORDER BY t.createdAt DESC")
    List<Transaction> findRecentByAccountId(@Param("accountId") Long accountId, @Param("since") Instant since);

    boolean existsByReferenceId(String referenceId);
}
