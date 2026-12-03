/*
 * Copyright (C) 2026 the MDMesh contributors. Licensed under the Apache License, Version 2.0.
 */
package com.hmdm.rest.resource.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdm.persistence.domain.AgentCommand;

import java.io.IOException;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A {@code device.wipe} asks to clear factory reset protection with {@code {"resetProtection": "clear"}}. Only an
 * agent that advertises {@code policy.factoryResetProtection} acts on it: an older one ignores it and wipes with FRP
 * kept. So such a wipe is refused when queued for any other device, and failed instead of delivered when the device
 * stopped advertising it meanwhile: a wipe that would keep FRP is never sent in place of one that clears it.
 */
public final class WipeResetProtection {
    static final String WIPE = "device.wipe";
    /** The queue refusal: the console says to wipe without clearing. */
    public static final String UNSUPPORTED = "error.agent.command.resetProtectionUnsupported";
    static final String NOT_DELIVERED = "not delivered: the device no longer advertises policy.factoryResetProtection, "
            + "so it would wipe and keep factory reset protection";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private WipeResetProtection() {}

    /**
     * {@link #UNSUPPORTED} for a wipe that asks to clear on a device that can't; else null. The device's tokens are
     * read only for such a wipe.
     */
    public static String queueProblem(String type, String payload, Supplier<Set<String>> deviceTokens) {
        return asksToClear(type, payload) && !ConfigReconciler.managesResetProtection(deviceTokens.get())
                ? UNSUPPORTED : null;
    }

    /**
     * Checks a queued command before it is delivered to a device with {@code deviceTokens}.
     *
     * @throws IllegalArgumentException with the reason, when it is a wipe that asks to clear and the device can't
     */
    public static void checkDelivery(AgentCommand command, Set<String> deviceTokens) {
        if (asksToClear(command.getType(), command.getPayload())
                && !ConfigReconciler.managesResetProtection(deviceTokens)) {
            throw new IllegalArgumentException(NOT_DELIVERED);
        }
    }

    /** As the agent reads it: only a string {@code clear} clears; anything else keeps FRP. */
    static boolean asksToClear(String type, String payload) {
        if (!WIPE.equals(type) || payload == null) return false;
        try {
            JsonNode body = MAPPER.readTree(payload);
            JsonNode value = body == null ? null : body.get("resetProtection");
            return value != null && value.isTextual() && "clear".equals(value.asText());
        } catch (IOException e) {
            return false;
        }
    }
}
