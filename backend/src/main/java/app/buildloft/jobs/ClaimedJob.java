package app.buildloft.jobs;

import java.util.UUID;

/** A job held under a lease. {@code leaseToken} must accompany every state change (fencing). */
public record ClaimedJob(long id, String type, String payloadJson, int attempt, int maxAttempts, UUID leaseToken) {}