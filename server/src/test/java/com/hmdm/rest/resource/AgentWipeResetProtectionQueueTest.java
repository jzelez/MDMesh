/*
 * Copyright (C) 2026 the MDMesh contributors. Licensed under the Apache License, Version 2.0.
 */
package com.hmdm.rest.resource;

import com.google.inject.Guice;
import com.hmdm.notification.AgentWakeHub;
import com.hmdm.persistence.AgentCommandDAO;
import com.hmdm.persistence.DeviceDAO;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.AgentCommand;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.mapper.DeviceMapper;
import com.hmdm.rest.json.Response;
import com.hmdm.rest.resource.support.InstallHashes;
import com.hmdm.security.SecurityContext;
import com.hmdm.testsupport.Fakes;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The console's Factory reset with "Also clear factory reset protection": queued only for a device whose agent
 * advertises policy.factoryResetProtection, never turned into a wipe that keeps it.
 */
public class AgentWipeResetProtectionQueueTest {

    private static final String CLEAR = "{\"resetProtection\":\"clear\"}";

    private final List<AgentCommand> queued = new ArrayList<>();
    private String capabilities;
    private AgentAdminResource resource;

    @Before
    public void setUp() {
        Device device = new Device();
        device.setId(1);
        device.setNumber("A");
        device.setCustomerId(1);
        UnsecureDAO unsecureDAO = new UnsecureDAO(null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, "files", 2, "launcher") {
            @Override public Device getDeviceByNumber(String number) { return "A".equals(number) ? device : null; }
        };
        AgentCommandDAO commandDAO = new AgentCommandDAO(null, null, null, null) {
            @Override public void insert(AgentCommand c) { queued.add(c); }
            @Override public String getDeviceCapabilities(String n) { return capabilities; }
        };
        AgentWakeHub wakeHub = new AgentWakeHub(commandDAO) {
            @Override public void wake(String n, String kind) { }
        };
        DeviceDAO deviceDAO = new DeviceDAO(new Fakes.FakeMapper<>(DeviceMapper.class)
                .answer("isDeviceAccessibleToUser", a -> true).mapper, null, Guice.createInjector(), null, 3);
        resource = new AgentAdminResource(null, commandDAO, unsecureDAO, deviceDAO, wakeHub, null, null,
                new InstallHashes(null, unsecureDAO), null);
        SecurityContext.init(Fakes.user(5, 1, "edit_devices", "devices"));
    }

    @After
    public void tearDown() {
        SecurityContext.release();
    }

    private Response wipe(String payload) {
        AgentCommand cmd = new AgentCommand();
        cmd.setType("device.wipe");
        cmd.setRequiresCapability("device.wipe");
        cmd.setPayload(payload);
        return resource.queueCommand("A", cmd);
    }

    @Test
    public void aClearIsRefusedForADeviceThatDoesNotAdvertiseIt() {
        capabilities = "{\"policy\":[\"factoryReset\"]}";
        Response r = wipe(CLEAR);
        assertEquals(Response.ResponseStatus.ERROR, r.getStatus());
        assertEquals("error.agent.command.resetProtectionUnsupported", r.getMessage());
        assertTrue(queued.isEmpty());
    }

    @Test
    public void aClearIsQueuedAsSentForADeviceThatAdvertisesIt() {
        capabilities = "{\"policy\":[\"factoryReset\",\"factoryResetProtection\"]}";
        assertEquals(Response.ResponseStatus.OK, wipe(CLEAR).getStatus());
        assertEquals(1, queued.size());
        assertEquals(CLEAR, queued.get(0).getPayload());
    }

    @Test
    public void aPlainWipeIsQueuedForAnyDevice() {
        capabilities = null;
        assertEquals(Response.ResponseStatus.OK, wipe(null).getStatus());
        assertEquals(1, queued.size());
    }
}
