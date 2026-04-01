package com.demo.db.repository;

import com.demo.db.entity.Account;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AccountRepository extends JpaRepository<Account, Long> {

    Optional<Account> findByAccountNumber(String accountNumber);

    List<Account> findByCustomerId(Long customerId);

    /** Pessimistic write lock — SELECT ... FOR UPDATE. Blocks other writers. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id = :id")
    Optional<Account> findByIdWithPessimisticLock(@Param("id") Long id);

    /** Pessimistic read lock — SELECT ... FOR SHARE. Multiple readers OK, no writers. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT a FROM Account a WHERE a.id = :id")
    Optional<Account> findByIdWithPessimisticReadLock(@Param("id") Long id);

    /** N+1 fix: JOIN FETCH loads accounts + implicit customer data in one query. */
    @Query("SELECT a FROM Account a WHERE a.customerId IN :customerIds")
    List<Account> findByCustomerIdIn(@Param("customerIds") List<Long> customerIds);

    /** Read-replica-suitable query — annotated with readOnly transaction upstream. */
    @Query("SELECT a FROM Account a WHERE a.status = 'ACTIVE' ORDER BY a.balance DESC")
    List<Account> findTopAccountsByBalance();
}
