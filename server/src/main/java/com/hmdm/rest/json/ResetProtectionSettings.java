/*
 * Copyright (C) 2026 the MDMesh contributors. Licensed under the Apache License, Version 2.0.
 */
package com.hmdm.rest.json;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.hmdm.util.ResetProtectionAccounts;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/** The customer's factory reset protection accounts, as Settings shows and saves them. */
@ApiModel(description = "Factory reset protection accounts")
@Getter
@Setter
@JsonIgnoreProperties(ignoreUnknown = true)
public class ResetProtectionSettings {
    @ApiModelProperty("The accounts, at most 10, in order: {id (1 to 30 digits), email (optional, operators only)}; "
            + "empty = none")
    private List<ResetProtectionAccounts.Account> accounts;

    public ResetProtectionSettings() {
    }

    public ResetProtectionSettings(List<ResetProtectionAccounts.Account> accounts) {
        this.accounts = accounts;
    }
}
