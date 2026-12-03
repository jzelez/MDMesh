/*
 * Copyright (C) 2026 the MDMesh contributors. Licensed under the Apache License, Version 2.0.
 */

package com.hmdm.plugins.audit.rest.filter;

import com.fasterxml.jackson.databind.JsonNode;
import com.hmdm.plugins.audit.persistence.domain.AuditLogRecord;
import org.junit.Test;

import javax.servlet.ServletException;
import java.io.IOException;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Saving the factory reset protection accounts is recorded with the account IDs, never the emails. */
public class ResetProtectionAuditTest {

    private static final String URI = "/rest/private/settings/resetProtection";

    @Test
    public void auditsSavingTheAccountsButNotReadingThem() {
        assertEquals(Optional.of(ResourceAuditInfo.UPDATE_RESET_PROTECTION), ResourceAuditInfo.findAuditInfo("POST", URI));
        assertFalse(ResourceAuditInfo.findAuditInfo("GET", URI).isPresent());
    }

    @Test
    public void theRecordKeepsTheAccountIdsAndDropsTheEmails() throws IOException, ServletException {
        String body = "{\"accounts\":[{\"id\":\"22\",\"email\":\"frp1@example.com\"},{\"id\":\" 11 \"},"
                + "{\"id\":\"frp2@example.com\"}]}";
        AuditLogRecord record = DeviceCommandAuditTest.audit("POST", URI, body, null);

        assertEquals("plugin.audit.action.update.reset.protection", record.getAction());
        JsonNode stored = AuditBodyMaskingTest.storedBody(record);
        assertEquals("{\"accountIds\":[\"22\",\"11\",\"<invalid>\"]}", stored.toString());
        assertFalse(record.getPayload(), record.getPayload().contains("example.com"));
    }

    @Test
    public void theStartupScrubKeepsAStoredRecordAsItIs() throws IOException, ServletException {
        String body = "{\"accounts\":[{\"id\":\"22\",\"email\":\"frp1@example.com\"},{\"id\":\"frp2@example.com\"}]}";
        String payload = DeviceCommandAuditTest.audit("POST", URI, body, null).getPayload();
        String action = "plugin.audit.action.update.reset.protection";

        String once = StoredPayloads.scrub(action, payload);
        assertEquals(payload, once);
        assertEquals(once, StoredPayloads.scrub(action, once));
        assertTrue(once, once.contains("{\"accountIds\":[\"22\",\"<invalid>\"]}"));
    }

    @Test
    public void anEmptyListIsRecordedAsClearingTheAccounts() throws IOException, ServletException {
        AuditLogRecord record = DeviceCommandAuditTest.audit("POST", URI, "{\"accounts\":[]}", null);
        assertEquals("{\"accountIds\":[]}", AuditBodyMaskingTest.storedBody(record).toString());
    }
}
