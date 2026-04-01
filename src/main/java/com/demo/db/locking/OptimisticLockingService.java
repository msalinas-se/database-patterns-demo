package com.demo.db.locking;

import com.demo.db.entity.Account;
import com.demo.db.entity.Transaction;
import com.demo.db.repository.AccountRepository;
import com.demo.db.repository.TransactionRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Optimistic Locking — the "optimistic" bet that conflicts are rare.
 *
 * <p><b>Mechanism:</b>
 * <ol>
 *   <li>Read the entity — Hibernate loads the {@code version} field</li>
 *   <li>Modify in application memory</li>
 *   <li>On commit — Hibernate appends {@code WHERE id = ? AND version = ?} to the UPDATE</li>
 *   <li>If 0 rows updated (another tx already incremented version) →
 *       {@link ObjectOptimisticLockingFailureException} is thrown</li>
 *   <li>Retry: re-read the current state and re-apply the business logic</li>
 * </ol>
 *
 * <p><b>Advantages over Pessimistic:</b>
 * <ul>
 *   <li>No DB-level lock → maximum read throughput (readers never block)</li>
 *   <li>Scales to many concurrent readers; only writers conflict</li>
 *   <li>No deadlock risk (there's nothing to deadlock on)</li>
 *   <li>Correct for "last writer wins is unacceptable" scenarios</li>
 * </ul>
 *
 * <p><b>When to use:</b> Read-heavy entities with infrequent concurrent writes.
 * Account balance reads (very frequent) + transfers (less frequent) = perfect fit.
 *
 * <p><b>When NOT to use:</b> High write contention on the same row → too many retries.
 * Example: a global counter incremented by thousands of concurrent requests.
 *
 * <p><b>Empower use case:</b>
 * User portfolio allocations — many users read simultaneously, but writes (rebalancing)
 * are infrequent and triggered by distinct users. Optimistic locking is ideal.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OptimisticLockingService {

    private static final int MAX_RETRIES = 5;

    private final AccountRepository   accountRepository;
    private final TransactionRepository txRepository;
    private final MeterRegistry        meterRegistry;

    /**
     * Transfer with optimistic locking + retry loop.
     *
     * <p>On conflict: re-read both accounts with the latest version and retry.
     * Retries are bounded by {@link #MAX_RETRIES} to prevent infinite loops under
     * extreme contention.
     */
    public TransferResult transfer(Long fromAccountId, Long toAccountId,
                                   BigDecimal amount, String referenceId) {
        int attempt = 0;
        while (attempt < MAX_RETRIES) {
            attempt++;
            try {
                TransferResult result = executeTransfer(fromAccountId, toAccountId, amount, referenceId);
                if (attempt > 1) {
                    counter("optimistic.retry.success").increment();
                    log.info("[OPTIMISTIC] Transfer succeeded on attempt {} refId={}", attempt, referenceId);
                }
                return result;
            } catch (ObjectOptimisticLockingFailureException e) {
                counter("optimistic.conflict").increment();
                log.warn("[OPTIMISTIC] Conflict on attempt {} refId={} — retrying. Cause: version mismatch",
                    attempt, referenceId);
                if (attempt == MAX_RETRIES) {
                    counter("optimistic.exhausted").increment();
                    throw new LockingException(
                        "Optimistic lock conflict after " + MAX_RETRIES + " retries for referenceId=" + referenceId, e);
                }
                // Exponential backoff: 10ms, 20ms, 40ms, 80ms
                try { Thread.sleep(10L * (1L << (attempt - 1))); }
                catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
            }
        }
        throw new LockingException("Unreachable");
    }

    @Transactional
    protected TransferResult executeTransfer(Long fromId, Long toId,
                                             BigDecimal amount, String referenceId) {
        // Idempotency check — if this referenceId was already processed, return cached result
        if (txRepository.existsByReferenceId(referenceId + "-debit")) {
            log.info("[OPTIMISTIC] Idempotent: referenceId={} already processed", referenceId);
            return new TransferResult(true, "Already processed (idempotent)", 0);
        }

        Account from = accountRepository.findById(fromId)
            .orElseThrow(() -> new IllegalArgumentException("Account not found: " + fromId));
        Account to   = accountRepository.findById(toId)
            .orElseThrow(() -> new IllegalArgumentException("Account not found: " + toId));

        if (from.getBalance().compareTo(amount) < 0) {
            throw new IllegalStateException("Insufficient balance: " + from.getBalance() + " < " + amount);
        }

        from.setBalance(from.getBalance().subtract(amount));
        to.setBalance(to.getBalance().add(amount));

        // Hibernate appends WHERE version = ? — throws ObjectOptimisticLockingFailureException if stale
        accountRepository.save(from);
        accountRepository.save(to);

        // Append transaction records (idempotency keys prevent double-posting)
        txRepository.save(Transaction.builder()
            .accountId(fromId).type(Transaction.Type.DEBIT)
            .amount(amount).balanceAfter(from.getBalance())
            .referenceId(referenceId + "-debit")
            .description("Transfer to " + to.getAccountNumber())
            .build());
        txRepository.save(Transaction.builder()
            .accountId(toId).type(Transaction.Type.CREDIT)
            .amount(amount).balanceAfter(to.getBalance())
            .referenceId(referenceId + "-credit")
            .description("Transfer from " + from.getAccountNumber())
            .build());

        counter("optimistic.transfer.success").increment();
        log.info("[OPTIMISTIC] Transfer complete from={} to={} amount={} version={}→{}",
            fromId, toId, amount, from.getVersion() - 1, from.getVersion());

        return new TransferResult(true, "Transfer complete", 1);
    }

    /**
     * Race condition demo — fires N concurrent transfers on the same account.
     * Shows how many conflicts/retries occur vs how many succeed.
     *
     * <p>Each thread tries to debit the same account simultaneously.
     * Without optimistic locking, concurrent reads would see stale balance
     * and all writes would succeed, overdrawing the account.
     * With optimistic locking, only one transaction wins per version increment;
     * losers retry with the correct (updated) balance.
     */
    @Async
    public CompletableFuture<RaceResult> simulateRace(Long accountId, BigDecimal debitAmount, int concurrency) {
        AtomicInteger successCount  = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        AtomicInteger failureCount  = new AtomicInteger();

        long start = System.currentTimeMillis();

        // Dummy "to" account for the race
        Account dummyTo = accountRepository.findAll().stream()
            .filter(a -> !a.getId().equals(accountId)).findFirst()
            .orElseThrow(() -> new IllegalStateException("No second account found"));

        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (int i = 0; i < concurrency; i++) {
            final String ref = "RACE-" + UUID.randomUUID().toString().substring(0, 8);
            futures.add(CompletableFuture.runAsync(() -> {
                try {
                    transfer(accountId, dummyTo.getId(), debitAmount, ref);
                    successCount.incrementAndGet();
                } catch (LockingException e) {
                    conflictCount.incrementAndGet();
                } catch (Exception e) {
                    failureCount.incrementAndGet();
                    log.warn("[RACE] Failure: {}", e.getMessage());
                }
            }));
        }

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        long durationMs = System.currentTimeMillis() - start;

        // Verify final balance consistency
        Account finalState = accountRepository.findById(accountId).orElseThrow();
        return CompletableFuture.completedFuture(new RaceResult(
            concurrency, successCount.get(), conflictCount.get(), failureCount.get(),
            durationMs, finalState.getBalance(), finalState.getVersion()
        ));
    }

    private Counter counter(String name) {
        return Counter.builder(name).register(meterRegistry);
    }

    public record TransferResult(boolean success, String message, int attempts) {}
    public record RaceResult(
        int total, int succeeded, int conflicted, int failed,
        long durationMs, BigDecimal finalBalance, Long finalVersion
    ) {}

    public static class LockingException extends RuntimeException {
        public LockingException(String msg) { super(msg); }
        public LockingException(String msg, Throwable cause) { super(msg, cause); }
    }
}
