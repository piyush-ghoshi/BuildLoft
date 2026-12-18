package app.buildloft.jobs;

/** What a handler receives. {@code attempt} starts at 1. */
public record JobContext(long jobId, String type, int attempt, int maxAttempts, String payloadJson) {}