package com.flagship.starter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.flagship.core.eval.EvaluationContext;
import com.flagship.core.eval.EvaluationResult;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

class UsageTrackingTest {

    private final List<UsageEvent> sent = new CopyOnWriteArrayList<>();

    private UsageRecorder newRecorder() {
        return new UsageRecorder(sent::addAll, Duration.ofMillis(50));
    }

    @Test
    void recordsOneExposureWithHashedUserKey() {
        UsageRecorder recorder = newRecorder();
        FlagClient inner = (flagKey, context) -> Optional.of(new EvaluationResult("on", true, null));
        FlagClient client = new UsageTrackingFlagClient(inner, recorder);

        Optional<EvaluationResult> result = client.evaluate("new-checkout",
                EvaluationContext.builder("user-1").build());
        recorder.close();   // sends everything still queued

        assertTrue(result.isPresent());
        assertEquals(1, sent.size());
        UsageEvent event = sent.get(0);
        assertEquals(UsageEvent.Type.EXPOSURE, event.type());
        assertEquals("new-checkout", event.flagKey());
        assertEquals("on", event.variation());
        assertEquals(UsageRecorder.hash("user-1"), event.userHash());
    }

    @Test
    void recordsNothingWhenTheFlagIsUnknown() {
        UsageRecorder recorder = newRecorder();
        FlagClient inner = (flagKey, context) -> Optional.empty();
        FlagClient client = new UsageTrackingFlagClient(inner, recorder);

        Optional<EvaluationResult> result = client.evaluate("missing",
                EvaluationContext.builder("user-1").build());
        recorder.close();

        assertTrue(result.isEmpty());
        assertTrue(sent.isEmpty());
    }

    @Test
    void goalTrackerRecordsGoalByUserKey() {
        UsageRecorder recorder = newRecorder();
        new GoalTracker(recorder).track("purchase", "user-2");
        recorder.close();

        assertEquals(1, sent.size());
        UsageEvent event = sent.get(0);
        assertEquals(UsageEvent.Type.GOAL, event.type());
        assertEquals("purchase", event.goal());
        assertNull(event.flagKey());
        assertEquals(UsageRecorder.hash("user-2"), event.userHash());
    }

    @Test
    void goalTrackerRecordsGoalByContext() {
        UsageRecorder recorder = newRecorder();
        new GoalTracker(recorder).track("signup", EvaluationContext.builder("user-3").build());
        recorder.close();

        assertEquals(1, sent.size());
        assertEquals("signup", sent.get(0).goal());
        assertEquals(UsageRecorder.hash("user-3"), sent.get(0).userHash());
    }
}