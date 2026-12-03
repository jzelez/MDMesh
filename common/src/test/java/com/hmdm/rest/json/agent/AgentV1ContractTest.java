package com.hmdm.rest.json.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Backward-compatibility gate for the agent-facing v1 wire contract. Golden payloads under
 * resources/contract/v1/ are exactly what an old (v1.0) agent sends. If a future change to the
 * agent DTOs would stop an old APK from enrolling/checking in — a removed/renamed/now-required
 * field, or intolerance of a newer agent's extra fields — these tests fail the build.
 *
 * Pure JSON (no DB), so it runs in CI without a database.
 */
public class AgentV1ContractTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private <T> T load(String file, Class<T> type) throws Exception {
        return mapper.readValue(getClass().getResourceAsStream("/contract/v1/" + file), type);
    }

    @Test
    public void checkin_v1_loads_with_load_bearing_fields() throws Exception {
        AgentCheckInRequest r = load("checkin.json", AgentCheckInRequest.class);
        assertEquals("dev-1", r.getDeviceId());
        assertEquals("abc123", r.getHardwareId());
        assertNotNull("capabilities must parse", r.getCapabilities());
        assertNotNull("state must parse", r.getState());
        assertEquals("14", r.getState().getAndroidRelease());
        assertNotNull("results must parse", r.getResults());
        assertEquals("5", r.getResults().get(0).getCommandId());
        assertEquals("done", r.getResults().get(0).getStatus());
        assertNotNull("telemetry JsonNode must be preserved", r.getTelemetry());
    }

    @Test
    public void enroll_v1_loads_with_load_bearing_fields() throws Exception {
        AgentEnrollRequest r = load("enroll.json", AgentEnrollRequest.class);
        assertEquals("tok", r.getEnrollToken());
        assertEquals("abc123", r.getHardwareId());
        assertNotNull("capabilities must parse", r.getCapabilities());
    }

    /** A newer agent sends fields this server version doesn't know — must be tolerated, not 400. */
    @Test
    public void newer_agent_extra_fields_are_tolerated() throws Exception {
        AgentCheckInRequest r = load("checkin-future.json", AgentCheckInRequest.class);
        assertEquals("dev-1", r.getDeviceId());
        assertEquals("14", r.getState().getAndroidRelease());
        assertEquals("0123abcd", r.getState().getAppliedConfigRevision());
    }

    /** Response fields the agent parses must keep their names. */
    @Test
    public void checkin_response_keeps_command_fields() throws Exception {
        AgentCommand cmd = mapper.readValue(
                "{\"commandId\":\"9\",\"type\":\"device.lock\"}", AgentCommand.class);
        AgentCheckInResponse resp = new AgentCheckInResponse(Collections.singletonList(cmd));
        String json = mapper.writeValueAsString(resp);
        assertTrue(json.contains("\"commandId\""));
        assertTrue(json.contains("\"type\""));
        assertTrue(json.contains("device.lock"));
        assertTrue(json.contains("\"commands\""));
    }

    /** The agent requires a sha256 on app.install only when the check-in says the server guarantees one. */
    @Test
    public void checkin_response_announces_install_integrity() throws Exception {
        String json = mapper.writeValueAsString(new AgentCheckInResponse(Collections.emptyList()));
        assertTrue(json, json.contains("\"installIntegrity\":\"required\""));
    }

    /** How much of the request the server took (protocol 1.3 results, 1.12 events): the agent resends the rest. */
    @Test
    public void checkin_response_reports_what_it_accepted() throws Exception {
        AgentCheckInResponse resp = new AgentCheckInResponse(Collections.emptyList());
        resp.setResultsAccepted(2);
        resp.setEventsAccepted(3);
        String json = mapper.writeValueAsString(resp);
        assertTrue(json, json.contains("\"resultsAccepted\":2"));
        assertTrue(json, json.contains("\"eventsAccepted\":3"));
    }

    /** config.apply factoryResetProtection (1.13): the field names the agent decodes, accounts in their order. */
    @Test
    public void config_apply_factory_reset_protection_keeps_its_shape() throws Exception {
        DesiredResetProtection frp = new DesiredResetProtection();
        frp.setAccounts(java.util.Arrays.asList("117234567890123456789", "109876543210987654321"));
        DesiredConfig doc = new DesiredConfig();
        doc.setFactoryResetProtection(frp);
        String json = mapper.writeValueAsString(doc);
        assertTrue(json, json.contains("\"factoryResetProtection\":{\"accounts\":"
                + "[\"117234567890123456789\",\"109876543210987654321\"]}"));
        frp.setAccounts(Collections.<String>emptyList());
        json = mapper.writeValueAsString(doc);
        assertTrue("empty = clear, never left out: " + json,
                json.contains("\"factoryResetProtection\":{\"accounts\":[]}"));
        // Optional: a document without it (not managed) has no such key at all.
        assertFalse(mapper.writeValueAsString(new DesiredConfig()).contains("factoryResetProtection"));
    }

    @Test
    public void enroll_response_keeps_secret_fields() throws Exception {
        String json = mapper.writeValueAsString(new AgentEnrollResponse("dev-1", "Default", "s3cr3t"));
        assertTrue(json.contains("\"deviceId\""));
        assertTrue(json.contains("\"deviceSecret\""));
    }
}
