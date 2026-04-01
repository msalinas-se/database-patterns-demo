package com.demo.db.readreplica;

import com.demo.db.entity.Account;
import com.demo.db.entity.Customer;
import com.demo.db.repository.AccountRepository;
import com.demo.db.repository.CustomerRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * Read Replica Routing Demo.
 *
 * <p>This service demonstrates how {@link com.demo.db.config.RoutingDataSource}
 * automatically routes transactions to the correct datasource:
 * <ul>
 *   <li>{@code @Transactional(readOnly = true)} → replica datasource</li>
 *   <li>{@code @Transactional} (write) → primary datasource</li>
 * </ul>
 *
 * <p>Watch the logs for {@code [ROUTING] → replica} vs {@code [ROUTING] → primary}
 * to see the routing in action.
 *
 * <p><b>Production read replica setup (AWS RDS):</b>
 * <pre>
 * app.datasource.primary.jdbc-url=jdbc:postgresql://mydb.cluster-xxx.us-east-1.rds.amazonaws.com:5432/mydb
 * app.datasource.replica.jdbc-url=jdbc:postgresql://mydb.cluster-ro-xxx.us-east-1.rds.amazonaws.com:5432/mydb
 * </pre>
 * RDS provides a reader endpoint that load-balances across all read replicas.
 * Writes to the reader endpoint are rejected.
 *
 * <p><b>Replication lag consideration:</b>
 * Read replicas have eventual consistency — there's a lag (typically <100ms on RDS)
 * between a write on primary and its appearance on replicas. For reads that must see
 * the latest write (e.g., "show me the order I just placed"), use
 * {@code @Transactional} (not readOnly) to force primary read.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReadReplicaDemoService {

    private final CustomerRepository customerRepository;
    private final AccountRepository  accountRepository;

    /**
     * Read-only query — routed to replica.
     * Log shows: [ROUTING] → replica (readOnly=true txActive=true)
     */
    @Transactional(readOnly = true)
    public List<Account> getTopAccountsByBalance() {
        log.info("[READ_REPLICA] Executing read-only query — will route to REPLICA");
        return accountRepository.findTopAccountsByBalance();
    }

    /**
     * Read-only query — routed to replica.
     */
    @Transactional(readOnly = true)
    public List<Customer> getAllCustomers() {
        log.info("[READ_REPLICA] Executing read-only customer list — will route to REPLICA");
        return customerRepository.findAll();
    }

    /**
     * Write operation — routed to primary.
     * Log shows: [ROUTING] → primary (readOnly=false txActive=true)
     */
    @Transactional
    public Customer createCustomer(String name, String email, String tier) {
        log.info("[READ_REPLICA] Write operation — will route to PRIMARY");
        Customer customer = Customer.builder()
            .name(name).email(email).tier(tier).build();
        return customerRepository.save(customer);
    }

    /**
     * Mixed service call: reads go to replica, writes go to primary.
     *
     * <p><b>Important caveat:</b> once a transaction starts (readOnly=false),
     * ALL operations in that transaction use the primary. You cannot mix
     * primary and replica within a single transaction.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> routingDemo() {
        long start = System.currentTimeMillis();

        List<Account> accounts = accountRepository.findAll();  // → replica
        long replicaLatency = System.currentTimeMillis() - start;

        return Map.of(
            "routedTo",       "replica",
            "readOnly",       true,
            "accountsLoaded", accounts.size(),
            "latencyMs",      replicaLatency,
            "explanation",    "@Transactional(readOnly=true) → RoutingDataSource returns 'replica' key → HikariCP pool for replica DB",
            "lagWarning",     "Read replicas have eventual consistency. Don't read-your-writes from replica after a write."
        );
    }
}
