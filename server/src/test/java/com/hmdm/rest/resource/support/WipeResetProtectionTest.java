/*
 * Copyright (C) 2026 the MDMesh contributors. Licensed under the Apache License, Version 2.0.
 */
package com.hmdm.rest.resource.support;

import com.hmdm.persistence.domain.AgentCommand;
import com.hmdm.util.DesiredConfigBuilder;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/** A wipe that asks to clear factory reset protection goes only to a device that can act on it. */
public class WipeResetProtectionTest {

    private static final String CLEAR = "{\"resetProtection\":\"clear\"}";
    private static final Set<String> FRP_AGENT = new HashSet<>(Arrays.asList(
            DesiredConfigBuilder.CAPABILITY, DesiredConfigBuilder.RESET_PROTECTION_CAPABILITY));
    private static final Set<String> OLD_AGENT = Collections.singleton(DesiredConfigBuilder.CAPABILITY);

    private static AgentCommand command(String type, String payload) {
        AgentCommand c = new AgentCommand();
        c.setType(type);
        c.setPayload(payload);
        return c;
    }

    @Test
    public void aClearIsRefusedForADeviceThatDoesNotAdvertiseIt() {
        assertEquals(WipeResetProtection.UNSUPPORTED,
                WipeResetProtection.queueProblem("device.wipe", CLEAR, () -> OLD_AGENT));
        assertEquals(WipeResetProtection.UNSUPPORTED,
                WipeResetProtection.queueProblem("device.wipe", CLEAR, () -> Collections.emptySet()));
        assertNull(WipeResetProtection.queueProblem("device.wipe", CLEAR, () -> FRP_AGENT));
    }

    @Test
    public void onlyAStringClearCounts() {
        // As the agent reads it: anything else keeps factory reset protection, which every agent can do.
        for (String payload : new String[]{null, "{}", "{\"resetProtection\":\"keep\"}", "{\"resetProtection\":true}",
                "not json"}) {
            assertNull(payload, WipeResetProtection.queueProblem("device.wipe", payload, () -> OLD_AGENT));
            WipeResetProtection.checkDelivery(command("device.wipe", payload), OLD_AGENT);
        }
        assertNull(WipeResetProtection.queueProblem("device.reboot", CLEAR, () -> OLD_AGENT));
    }

    @Test
    public void aQueuedClearFailsAtDeliveryWhenTheDeviceLostIt() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> WipeResetProtection.checkDelivery(command("device.wipe", CLEAR), OLD_AGENT));
        assertEquals(WipeResetProtection.NOT_DELIVERED, e.getMessage());
        WipeResetProtection.checkDelivery(command("device.wipe", CLEAR), FRP_AGENT);
    }
}
