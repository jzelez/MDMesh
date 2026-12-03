/*
 * Copyright (C) 2026 the MDMesh contributors. Licensed under the Apache License, Version 2.0.
 */
package com.hmdm.rest.json.agent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * Factory reset protection section of {@link DesiredConfig} (protocol 1.13): the Google account IDs a reset device
 * asks for during setup. Non-empty = set the policy with these accounts, in this order; empty = clear the policy
 * MDMesh set.
 */
@Getter
@Setter
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class DesiredResetProtection {
    private List<String> accounts;
}
