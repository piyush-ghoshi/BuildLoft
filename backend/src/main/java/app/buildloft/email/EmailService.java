package app.buildloft.email;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.jobs.JobQueue;
import app.buildloft.jobs.NewJob;
import java.util.Map;
import java.util.Optional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The entry point for feature code that wants an email sent.
 *
 * <p>{@link #enqueue} runs inside the caller's transaction: it records the message and a send job, and never
 * contacts a provider, so the request returns at once and the email exists only if the caller's change commits.
 * Delivery is at least once (see SendEmailHandler for the one narrow duplicate window).
 *
 * <p>Account enumeration: this method never throws for throttling or suppression and does the same work
 * whatever the outcome. The caller (sign-up, resend, recovery) must give an identical response and take a
 * similar time for every outcome.
 */
public class EmailService {

    public static final String JOB_TYPE = "email.send";
    static final int MAX_KEY_LENGTH = 200;

    private final EmailRepository repository;
    private final JobQueue jobs;
    private final EmailProperties properties;
    private final BuildloftProperties app;
    private final EmailHasher hasher;
    private final EmailTemplates templates;
    private final EmailMetrics metrics;

    public EmailService(
            EmailRepository repository,
            JobQueue jobs,
            EmailProperties properties,
            BuildloftProperties app,
            EmailHasher hasher,
            EmailTemplates templates,
            EmailMetrics metrics) {
        this.repository = repository;
        this.jobs = jobs;
        this.properties = properties;
        this.app = app;
        this.hasher = hasher;
        this.templates = templates;
        this.metrics = metrics;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public EnqueueResult enqueue(EmailRequest request) {
        validate(request);
        MessageType type = request.type();
        String address = AddressValidator.normalize(request.recipient());
        byte[] recipientHash = hasher.recipient(type, address);
        byte[] requesterHash = request.requesterKey() == null ? null : hasher.requester(type, request.requesterKey());

        lockForLimits(recipientHash, requesterHash);

        Optional<Long> existing = repository.findIdByKey(request.idempotencyKey());
        if (existing.isPresent()) {
            return result(EnqueueResult.Outcome.DUPLICATE, existing.get(), "duplicate");
        }

        if (type.category() == MessageType.Category.NOTIFICATION && !app.features().emailNotifications()) {
            return finished(request, "SUPPRESSED", EnqueueResult.Outcome.SUPPRESSED, "suppressed");
        }

        EmailProperties.Limits limits = properties.throttle().forType(type);
        boolean overLimit = repository.countAcceptedForRecipient(recipientHash, type) >= limits.recipientPerHour()
                || (requesterHash != null && repository.countAcceptedForRequester(requesterHash, type) >= limits.requesterPerHour())
                || repository.countAcceptedGlobally(type) >= limits.globalPerHour();
        if (overLimit) {
            return finished(request, "THROTTLED", EnqueueResult.Outcome.THROTTLED, "throttled");
        }

        Optional<Long> id = repository.insertPending(
                request.idempotencyKey(), type, request.template(), address, request.params(), recipientHash, requesterHash);
        if (id.isEmpty()) {
            // Exceptional path: another transaction inserted the same key after our lookup (possible when the same
            // key arrives with a different address or requester, because those hold different locks). Our INSERT
            // waited for that transaction to finish and did nothing, so we read the row it committed.
            return result(EnqueueResult.Outcome.DUPLICATE, repository.findIdByKey(request.idempotencyKey()).orElseThrow(), "duplicate");
        }
        jobs.enqueue(new NewJob(JOB_TYPE, request.idempotencyKey(), EmailJobPayload.of(id.get()), null, null));
        return result(EnqueueResult.Outcome.QUEUED, id.get(), "queued");
    }

    /**
     * Makes the recipient limit and the requester limit exact under concurrency: one request at a time per address
     * and type, and one at a time per requester and type, so two concurrent requests cannot both pass the same limit.
     * The locks last until the caller's transaction ends. They are always taken in ascending key order, so two
     * requests that share a requester and a recipient in different combinations can never wait on each other in a
     * circle. A transaction that calls enqueue more than once must keep it short, because it holds every lock it took.
     *
     * <p>The global limit is deliberately NOT locked: a lock there would make every enqueue of a type wait for the
     * one before it until its transaction commits. The global cap therefore stays soft, by at most the number of
     * enqueue transactions open at once minus one, which the connection pool bounds (see jobs-and-email.md).
     */
    private void lockForLimits(byte[] recipientHash, byte[] requesterHash) {
        long recipientKey = EmailHasher.lockKey(recipientHash);
        if (requesterHash == null) {
            repository.lock(recipientKey);
            return;
        }
        long requesterKey = EmailHasher.lockKey(requesterHash);
        if (requesterKey == recipientKey) {
            repository.lock(recipientKey);
            return;
        }
        repository.lock(Math.min(recipientKey, requesterKey));
        repository.lock(Math.max(recipientKey, requesterKey));
    }

    private EnqueueResult finished(EmailRequest request, String status, EnqueueResult.Outcome outcome, String metric) {
        Optional<Long> id = repository.insertFinished(request.idempotencyKey(), request.type(), request.template(), status);
        long messageId = id.orElseGet(() -> repository.findIdByKey(request.idempotencyKey()).orElseThrow());
        return result(id.isPresent() ? outcome : EnqueueResult.Outcome.DUPLICATE, messageId, id.isPresent() ? metric : "duplicate");
    }

    private EnqueueResult result(EnqueueResult.Outcome outcome, long id, String metric) {
        metrics.outcomeAfterCommit(metric);
        return new EnqueueResult(outcome, id);
    }

    /** Messages here never contain the address, a parameter value or a key, because exception text reaches logs. */
    private void validate(EmailRequest r) {
        require(r != null && r.type() != null, "email request and type are required");
        require(r.idempotencyKey() != null && !r.idempotencyKey().isBlank() && r.idempotencyKey().length() <= MAX_KEY_LENGTH,
                "idempotency key must be 1 to " + MAX_KEY_LENGTH + " characters");
        require(!AddressValidator.hasHeaderUnsafeCharacter(r.idempotencyKey()), "idempotency key contains a control character");
        // Keys outlive the address (14 days in the message table, 7 in the job table), so they must not carry one.
        require(r.idempotencyKey().indexOf('@') < 0, "idempotency key must not contain an email address");
        require(r.recipient() != null && AddressValidator.isValid(r.recipient()), "recipient address is not valid");
        require(r.template() != null, "template is required");
        EmailTemplate template = templates.require(r.template());
        Map<String, String> params = r.params() == null ? Map.of() : r.params();
        for (String required : template.requiredParams()) {
            require(params.get(required) != null, "template parameter missing: " + required);
        }
        require(params.size() <= 20, "too many template parameters");
        for (Map.Entry<String, String> e : params.entrySet()) {
            require(e.getKey() != null && e.getValue() != null, "template parameters must not be null");
            require(e.getValue().length() <= 2000, "template parameter too long: " + e.getKey());
            require(!AddressValidator.hasHeaderUnsafeCharacter(e.getValue()), "template parameter contains a line break or NUL: " + e.getKey());
        }
        require(r.requesterKey() == null || (r.requesterKey().length() <= 200 && !AddressValidator.hasHeaderUnsafeCharacter(r.requesterKey())),
                "requester key is not valid");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}