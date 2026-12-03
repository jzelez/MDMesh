package com.hmdm.rest.json.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * The console reads configStatus.resetProtectionNotEnforced and resetProtectionSupported; both are always present,
 * false by default.
 */
public class ConfigStatusViewResetProtectionTest {

    @Test
    public void theFlagIsAlwaysSerialized() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ConfigStatusView v = new ConfigStatusView();
        String json = mapper.writeValueAsString(v);
        assertTrue(json, json.contains("\"resetProtectionNotEnforced\":false"));
        v.setResetProtectionNotEnforced(true);
        json = mapper.writeValueAsString(v);
        assertTrue(json, json.contains("\"resetProtectionNotEnforced\":true"));
    }

    @Test
    public void theSupportedFlagIsAlwaysSerialized() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ConfigStatusView v = new ConfigStatusView();
        assertTrue(mapper.writeValueAsString(v).contains("\"resetProtectionSupported\":false"));
        v.setResetProtectionSupported(true);
        assertTrue(mapper.writeValueAsString(v).contains("\"resetProtectionSupported\":true"));
    }
}
