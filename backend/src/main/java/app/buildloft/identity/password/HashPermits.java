package app.buildloft.identity.password;

import app.buildloft.identity.password.PasswordHashingBusyException.Reason;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Bounds password hashing (FR-ID-025, design "Permit pool"): at most {@code permits} hashes run at once, at most
 * {@code maxWaiting} requests wait for a permit, and none waits longer than {@code maxWait}. A request that finds the
 * waiting queue full is refused at once; one whose wait runs out is refused then. Waiting holds a request thread but
 * never a database connection (the hasher refuses to run inside a transaction). The semaphore is fair, so waiters are
 * served in arrival order.
 */
public final class HashPermits {

    private final int permits;
    private final int maxWaiting;
    private final long maxWaitNanos;
    private final Duration retryAfter;
    private final Semaphore running;
    private final AtomicInteger waiting = new AtomicInteger();
    private final AtomicLong refusedQueueFull = new AtomicLong();
    private final AtomicLong refusedTimeout = new AtomicLong();

    public HashPermits(int permits, int maxWaiting, Duration maxWait, Duration retryAfter) {
        if (permits < 1 || maxWaiting < 0 || maxWait.isNegative()) {
            throw new IllegalArgumentException("permits must be at least 1, max waiting and max wait not negative");
        }
        this.permits = permits;
        this.maxWaiting = maxWaiting;
        this.maxWaitNanos = maxWait.toNanos();
        this.retryAfter = retryAfter;
        this.running = new Semaphore(permits, true);
    }

    /** Runs the work under a permit, or throws {@link PasswordHashingBusyException} without running it. */
    public <T> T call(Supplier<T> work) {
        acquire();
        try {
            return work.get();
        } finally {
            running.release();
        }
    }

    private void acquire() {
        try {
            // tryAcquire with a timeout respects fairness: it does not overtake requests already waiting.
            if (running.tryAcquire(0, TimeUnit.NANOSECONDS)) {
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PasswordHashingBusyException(Reason.INTERRUPTED, retryAfter);
        }
        int before = waiting.getAndUpdate(w -> w < maxWaiting ? w + 1 : w);
        if (before >= maxWaiting) {
            refusedQueueFull.incrementAndGet();
            throw new PasswordHashingBusyException(Reason.QUEUE_FULL, retryAfter);
        }
        try {
            if (!running.tryAcquire(maxWaitNanos, TimeUnit.NANOSECONDS)) {
                refusedTimeout.incrementAndGet();
                throw new PasswordHashingBusyException(Reason.WAIT_TIMEOUT, retryAfter);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PasswordHashingBusyException(Reason.INTERRUPTED, retryAfter);
        } finally {
            waiting.decrementAndGet();
        }
    }

    /** Hashes running now. */
    public int running() {
        return permits - running.availablePermits();
    }

    /** Requests waiting for a permit now. */
    public int waiting() {
        return waiting.get();
    }

    public int permits() {
        return permits;
    }

    public int maxWaiting() {
        return maxWaiting;
    }

    public long refusedQueueFull() {
        return refusedQueueFull.get();
    }

    public long refusedTimeout() {
        return refusedTimeout.get();
    }
}
