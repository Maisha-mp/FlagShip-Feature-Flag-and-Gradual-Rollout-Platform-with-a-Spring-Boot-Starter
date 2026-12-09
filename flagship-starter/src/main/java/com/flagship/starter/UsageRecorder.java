package com.flagship.starter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Collects exposure and goal events in a bounded queue and hands them to a sender in batches,
 * on a background thread. Recording never blocks the caller: when the queue is full the event
 * is dropped and counted. User keys leave the application only as SHA-256 hashes.
 */
public final class UsageRecorder implements AutoCloseable {

    static final int DEFAULT_CAPACITY = 10_000;
    static final int BATCH_SIZE = 500;

    private static final System.Logger LOG = System.getLogger(UsageRecorder.class.getName());

    private final BlockingQueue<UsageEvent> queue;
    private final Consumer<List<UsageEvent>> sender;
    private final Duration flushInterval;
    private final AtomicLong dropped = new AtomicLong();
    private final Thread worker;
    private volatile boolean running = true;

    public UsageRecorder(Consumer<List<UsageEvent>> sender, Duration flushInterval) {
        this(sender, flushInterval, DEFAULT_CAPACITY);
    }

    UsageRecorder(Consumer<List<UsageEvent>> sender, Duration flushInterval, int capacity) {
        this.sender = sender;
        this.flushInterval = flushInterval;
        this.queue = new ArrayBlockingQueue<>(capacity);
        this.worker = new Thread(this::run, "flagship-usage");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    public void recordExposure(String flagKey, String variation, String userKey) {
        offer(UsageEvent.exposure(flagKey, variation, hash(userKey), Instant.now()));
    }

    public void recordGoal(String goal, String userKey) {
        offer(UsageEvent.goal(goal, hash(userKey), Instant.now()));
    }

    /** How many events were dropped because the queue was full, or because sending failed. */
    public long dropped() {
        return dropped.get();
    }

    /** How many events are waiting to be sent right now. */
    public int queued() {
        return queue.size();
    }

    private void offer(UsageEvent event) {
        if (!queue.offer(event)) {
            dropped.incrementAndGet();
        }
    }

    private void run() {
        while (running) {
            List<UsageEvent> batch = new ArrayList<>(BATCH_SIZE);
            try {
                UsageEvent first = queue.poll(flushInterval.toMillis(), TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                batch.add(first);
                long deadline = System.nanoTime() + flushInterval.toNanos();
                while (batch.size() < BATCH_SIZE) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) {
                        break;
                    }
                    UsageEvent next = queue.poll(remaining, TimeUnit.NANOSECONDS);
                    if (next == null) {
                        break;
                    }
                    batch.add(next);
                }
            } catch (InterruptedException e) {
                send(batch);   // close() asked us to stop: send what we already hold
                return;
            }
            send(batch);
        }
    }

    private void send(List<UsageEvent> batch) {
        if (batch.isEmpty()) {
            return;
        }
        try {
            sender.accept(batch);
        } catch (RuntimeException e) {
            dropped.addAndGet(batch.size());
            LOG.log(System.Logger.Level.WARNING,
                    "FlagShip: could not send {0} usage events, they are dropped: {1}",
                    batch.size(), e.getMessage());
        }
    }

    /** Stops the background thread and sends whatever is still queued. Never throws. */
    @Override
    public void close() {
        running = false;
        worker.interrupt();
        try {
            worker.join(2_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        List<UsageEvent> rest = new ArrayList<>();
        queue.drainTo(rest);
        for (int i = 0; i < rest.size(); i += BATCH_SIZE) {
            send(new ArrayList<>(rest.subList(i, Math.min(i + BATCH_SIZE, rest.size()))));
        }
    }

    static String hash(String userKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(userKey.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}