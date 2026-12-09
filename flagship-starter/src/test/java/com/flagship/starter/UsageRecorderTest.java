package com.flagship.starter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

class UsageRecorderTest {

    @Test
    void sendsEverythingRecordedWhenClosed() {
        List<UsageEvent> sent = new CopyOnWriteArrayList<>();
        UsageRecorder recorder = new UsageRecorder(sent::addAll, Duration.ofMinutes(10));
        recorder.recordExposure("new-checkout", "on", "alice");
        recorder.recordExposure("new-checkout", "off", "bob");
        recorder.recordGoal("purchase", "alice");
        recorder.close();

        assertEquals(3, sent.size());
        assertEquals(UsageEvent.Type.EXPOSURE, sent.get(0).type());
        assertEquals("new-checkout", sent.get(0).flagKey());
        assertEquals(UsageEvent.Type.GOAL, sent.get(2).type());
        assertEquals("purchase", sent.get(2).goal());
    }

    @Test
    void userKeysLeaveOnlyAsHashes() {
        List<UsageEvent> sent = new CopyOnWriteArrayList<>();
        UsageRecorder recorder = new UsageRecorder(sent::addAll, Duration.ofMinutes(10));
        recorder.recordExposure("flag", "on", "alice");
        recorder.recordGoal("purchase", "alice");
        recorder.close();

        for (UsageEvent e : sent) {
            assertNotEquals("alice", e.userHash());
            assertEquals(64, e.userHash().length());
        }
        assertEquals(sent.get(0).userHash(), sent.get(1).userHash());
    }

    @Test
    void recordingNeverBlocksWhenTheSenderIsStuck() {
        CountDownLatch release = new CountDownLatch(1);
        List<UsageEvent> sent = new CopyOnWriteArrayList<>();
        UsageRecorder recorder = new UsageRecorder(batch -> {
            await(release);
            sent.addAll(batch);
        }, Duration.ofMillis(10), 2);

        for (int i = 0; i < 1000; i++) {
            recorder.recordExposure("flag", "on", "user-" + i);
        }
        // At most one batch (up to 500 events) is held by the stuck sender, and 2 wait in the queue.
        assertTrue(recorder.dropped() >= 400, "dropped: " + recorder.dropped());

        release.countDown();
        recorder.close();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}