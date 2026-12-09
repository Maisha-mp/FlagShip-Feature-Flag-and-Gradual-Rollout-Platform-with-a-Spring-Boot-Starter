package com.flagship.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flagship.codec.Snapshot;
import com.flagship.codec.SnapshotCodec;
import com.flagship.core.eval.EvaluationContext;
import com.flagship.core.eval.EvaluationResult;
import com.flagship.core.eval.FlagEvaluator;
import com.flagship.core.model.Environment;
import com.flagship.core.model.Flag;
import com.flagship.server.api.EvaluationRequest;
import com.flagship.server.service.EvaluationService;
import java.util.BitSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;

/**
 * QA4: for 1,000,000 user keys the client (snapshot JSON + FlagEvaluator) must match the server
 * preview exactly, and a ramp from 10% to 20% must keep every user who was in at 10%.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:qa4;DB_CLOSE_DELAY=-1",
        "spring.jpa.show-sql=false",
        "flagship.enabled=false",
        "flagship.security.admin-password=admin-test-pw-1"
})
class Qa4PreviewTest {

    private static final int KEYS = 1_000_000;
    private static final String PROJECT = "qa4-app";
    private static final String FLAG = "rollout-test";
    private static final String PATH =
            "/api/projects/" + PROJECT + "/flags/" + FLAG + "/environments/PRODUCTION";

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    EvaluationService evaluationService;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(rest, port);
    }

    @Test
    void clientMatchesServerAndRampKeepsEarlyUsers() throws Exception {
        api.createProject(PROJECT, "admin");
        api.createFlag(PROJECT, FLAG, "admin", null);

        // Stage 1: 10%
        TestApi.expect(200, api.call(HttpMethod.PUT, PATH, config(10), "admin", null));
        Flag at10 = loadSnapshotFlag();
        BitSet in10 = new BitSet(KEYS);
        int mismatches10 = compareAll("10%", at10, in10);

        // Stage 2: ramp to 20%
        TestApi.expect(200, api.call(HttpMethod.PUT, PATH, config(20), "admin", null));
        Flag at20 = loadSnapshotFlag();
        BitSet in20 = new BitSet(KEYS);
        int mismatches20 = compareAll("20%", at20, in20);

        // Every user who was in at 10% must still be in at 20%
        int dropped = 0;
        for (int i = in10.nextSetBit(0); i >= 0; i = in10.nextSetBit(i + 1)) {
            if (!in20.get(i)) {
                dropped++;
            }
        }

        System.out.println("QA4 ramp: 10% in " + in10.cardinality() + ", 20% in " + in20.cardinality()
                + ", dropped from 10% group " + dropped);
        assertEquals(0, mismatches10);
        assertEquals(0, mismatches20);
        assertEquals(0, dropped);
        assertTrue(in10.cardinality() > 0);
        assertTrue(in20.cardinality() > in10.cardinality());
    }

    private String config(int percent) {
        return "{\"killSwitchOn\":false,\"offVariation\":\"off\",\"defaultVariation\":\"off\","
                + "\"userTargets\":{\"vip-1\":\"on\"},\"rules\":[],"
                + "\"rollout\":{\"variation\":\"on\",\"percent\":" + percent + "}}";
    }

    private Flag loadSnapshotFlag() throws Exception {
        String json = api.call(HttpMethod.GET,
                "/api/projects/" + PROJECT + "/snapshot?env=PRODUCTION", null, "admin", null).getBody();
        Snapshot snapshot = new SnapshotCodec(new ObjectMapper()).fromJson(json);
        return snapshot.flag(FLAG);
    }

    /** Compares client and server for every key; records keys that are "on" in the BitSet. */
    private int compareAll(String stage, Flag clientFlag, BitSet on) {
        FlagEvaluator evaluator = new FlagEvaluator();
        int mismatches = 0;
        long start = System.nanoTime();
        for (int i = 0; i < KEYS; i++) {
            String key = "user-" + i;
            EvaluationResult client = evaluator.evaluate(clientFlag, Environment.PRODUCTION,
                    EvaluationContext.builder(key).build());
            EvaluationResult server = evaluationService.preview(PROJECT, FLAG, Environment.PRODUCTION,
                    new EvaluationRequest(key, null));
            if (!client.equals(server)) {
                mismatches++;
                if (mismatches <= 5) {
                    System.out.println("QA4 MISMATCH " + stage + " " + key
                            + ": client " + client + " server " + server);
                }
            }
            if ("on".equals(client.variationName())) {
                on.set(i);
            }
            if (i > 0 && i % 100_000 == 0) {
                System.out.println("QA4 progress " + stage + ": " + i + " keys");
            }
        }
        long seconds = (System.nanoTime() - start) / 1_000_000_000L;

        // the user target must win on both sides at this stage
        EvaluationResult vipClient = evaluator.evaluate(clientFlag, Environment.PRODUCTION,
                EvaluationContext.builder("vip-1").build());
        EvaluationResult vipServer = evaluationService.preview(PROJECT, FLAG, Environment.PRODUCTION,
                new EvaluationRequest("vip-1", null));
        assertEquals(vipClient, vipServer);

        System.out.println("QA4 " + stage + " comparison: " + KEYS + " keys, " + mismatches
                + " mismatches, " + on.cardinality() + " in rollout ("
                + (100.0 * on.cardinality() / KEYS) + "%), " + seconds + " s");
        return mismatches;
    }
}