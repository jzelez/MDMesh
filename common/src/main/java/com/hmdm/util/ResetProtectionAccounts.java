/*
 * Copyright (C) 2026 the MDMesh contributors. Licensed under the Apache License, Version 2.0.
 */
package com.hmdm.util;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A customer's factory reset protection accounts (Settings, {@code settings.frpAccounts}): a Google account ID, digits
 * only, and an optional email operators see. At most {@link #MAX}, stored as a JSON array in the order given, NULL for
 * none. Only the IDs reach devices ({@link #ids}).
 */
public final class ResetProtectionAccounts {
    /** The most accounts a customer may set. */
    public static final int MAX = 10;
    /** The longest email kept. */
    public static final int MAX_EMAIL = 254;
    private static final Pattern ACCOUNT_ID = Pattern.compile("[0-9]{1,30}");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]*@[^@\\s]*");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<List<Account>> ACCOUNT_LIST = new TypeReference<List<Account>>() {};

    private ResetProtectionAccounts() {}

    /** One account: its Google account ID and, for operators only, its email (null for none). */
    @ApiModel(description = "A factory reset protection account")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class Account {
        @ApiModelProperty("Google account ID, 1 to 30 digits; sent to devices")
        private String id;
        @ApiModelProperty("The account's email, shown to operators only; never sent to devices")
        private String email;

        public Account() {}

        public Account(String id, String email) {
            this.id = id;
            this.email = email;
        }

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }

        @Override public boolean equals(Object o) {
            if (!(o instanceof Account)) return false;
            Account a = (Account) o;
            return Objects.equals(id, a.id) && Objects.equals(email, a.email);
        }

        @Override public int hashCode() { return Objects.hash(id, email); }

        @Override public String toString() { return email == null ? id : id + " <" + email + ">"; }
    }

    /**
     * The accounts to store: ID and email trimmed, a blank email null, entries with a blank ID and later repeats of an
     * ID dropped, in the order given. Null when an ID is not 1 to 30 digits, an email is not one {@code @} without
     * spaces of at most {@link #MAX_EMAIL} characters, or more than {@link #MAX} remain. A null list is none.
     */
    public static List<Account> normalize(Collection<Account> accounts) {
        List<Account> kept = new ArrayList<Account>();
        Set<String> seen = new HashSet<String>();
        if (accounts != null) {
            for (Account a : accounts) {
                String id = a == null ? "" : trimmed(a.getId());
                if (id.isEmpty()) continue;
                if (!ACCOUNT_ID.matcher(id).matches()) return null;
                String email = trimmed(a.getEmail());
                if (!email.isEmpty() && !validEmail(email)) return null;
                if (seen.add(id)) kept.add(new Account(id, email.isEmpty() ? null : email));
            }
        }
        return kept.size() > MAX ? null : kept;
    }

    /** The column value for normalized accounts: a JSON array, or null for none. */
    public static String toColumn(List<Account> accounts) {
        if (accounts == null || accounts.isEmpty()) return null;
        try {
            return MAPPER.writeValueAsString(accounts);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Factory reset protection accounts not serializable", e);
        }
    }

    /**
     * The accounts in a column value, in order; empty for NULL or a value that is not a JSON array of accounts. An
     * entry a direct SQL write left malformed is dropped (a malformed email alone is cleared), and only the first
     * {@link #MAX} count, so the agent is never sent an ID it would refuse.
     */
    public static List<Account> fromColumn(String column) {
        if (column == null || column.trim().isEmpty()) return Collections.emptyList();
        List<Account> stored;
        try {
            stored = MAPPER.readValue(column, ACCOUNT_LIST);
        } catch (IOException e) {
            return Collections.emptyList();
        }
        if (stored == null) return Collections.emptyList();
        List<Account> kept = new ArrayList<Account>();
        Set<String> seen = new HashSet<String>();
        for (Account a : stored) {
            if (kept.size() == MAX) break;
            String id = a == null ? "" : trimmed(a.getId());
            if (!ACCOUNT_ID.matcher(id).matches() || !seen.add(id)) continue;
            String email = trimmed(a.getEmail());
            kept.add(new Account(id, validEmail(email) ? email : null));
        }
        return kept;
    }

    /** The accounts' IDs, in order: what devices are sent. */
    public static List<String> ids(List<Account> accounts) {
        List<String> ids = new ArrayList<String>();
        if (accounts != null) for (Account a : accounts) ids.add(a.getId());
        return ids;
    }

    private static boolean validEmail(String email) {
        return email.length() <= MAX_EMAIL && EMAIL.matcher(email).matches();
    }

    private static String trimmed(String s) {
        return s == null ? "" : s.trim();
    }
}
