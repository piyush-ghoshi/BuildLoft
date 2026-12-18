package app.buildloft.email;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Email counters. The only tag is the outcome; never an address, a template parameter or a message id. */
public class EmailMetrics {

    private final MeterRegistry registry;

    public EmailMetrics(MeterRegistry registry, CircuitBreaker breaker) {
        this.registry = registry;
        Gauge.builder("buildloft.email.breaker.open", breaker, b -> b.isOpen() ? 1 : 0).register(registry);
    }

    /** For outcomes decided while enqueueing: counted only if the caller's transaction commits. */
    void outcomeAfterCommit(String outcome) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    outcome(outcome);
                }
            });
        } else {
            outcome(outcome);
        }
    }

    void outcome(String outcome) {
        registry.counter("buildloft.email.outcome", "outcome", outcome).increment();
    }
}