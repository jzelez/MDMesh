package com.hmdm.util;

import com.hmdm.util.ResetProtectionAccounts.Account;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** Factory reset protection accounts as Settings stores them: digits-only IDs with an optional email, at most 10. */
public class ResetProtectionAccountsTest {

    private static Account a(String id) {
        return new Account(id, null);
    }

    private static Account a(String id, String email) {
        return new Account(id, email);
    }

    private static List<Account> normalize(Account... accounts) {
        return ResetProtectionAccounts.normalize(Arrays.asList(accounts));
    }

    @Test
    public void trimsDropsBlankIdsAndRepeatsAndKeepsTheOrder() {
        assertEquals(Arrays.asList(a("22", "frp1@example.com"), a("11"), a("33")),
                normalize(a(" 22", " frp1@example.com "), a(""), a("11 ", " "), null, a("22", "other@example.com"),
                        a("   ", "x@example.com"), a(null), a("33", null)));
    }

    @Test
    public void noneIsAnEmptyList() {
        assertEquals(Collections.emptyList(), ResetProtectionAccounts.normalize(null));
        assertEquals(Collections.emptyList(), normalize(a(""), a(" ")));
    }

    @Test
    public void anIdThatIsNotOneToThirtyDigitsIsRefused() {
        assertNull(normalize(a("11"), a("user@example.com")));
        assertNull(normalize(a("-11")));
        assertNull(normalize(a("1 1")));
        assertNull(normalize(a("1,1")));
        assertNull(normalize(a("1234567890123456789012345678901")));
        assertEquals(Arrays.asList(a("123456789012345678901234567890")), normalize(a("123456789012345678901234567890")));
    }

    @Test
    public void anEmailIsBlankOrOneAtWithoutSpacesUpTo254() {
        assertNull(normalize(a("11", "frp.example.com")));
        assertNull(normalize(a("11", "a@b@example.com")));
        assertNull(normalize(a("11", "a b@example.com")));
        assertNull(normalize(a("11", "frp\t@example.com")));
        String local = new String(new char[242]).replace('\0', 'a');
        assertEquals(254, (local + "@example.com").length());
        assertEquals(Arrays.asList(a("11", local + "@example.com")), normalize(a("11", local + "@example.com")));
        assertNull(normalize(a("11", "a" + local + "@example.com")));
    }

    @Test
    public void atMostTenAfterRepeatsAreDropped() {
        List<Account> ten = new ArrayList<Account>();
        for (int i = 1; i <= 10; i++) ten.add(a(String.valueOf(i)));
        List<Account> withRepeat = new ArrayList<Account>(ten);
        withRepeat.add(a("1"));
        assertEquals(ten, ResetProtectionAccounts.normalize(withRepeat));
        List<Account> eleven = new ArrayList<Account>(ten);
        eleven.add(a("11"));
        assertNull(ResetProtectionAccounts.normalize(eleven));
    }

    @Test
    public void theColumnIsAJsonArrayOrNull() {
        assertEquals("[{\"id\":\"22\",\"email\":\"frp1@example.com\"},{\"id\":\"11\"}]",
                ResetProtectionAccounts.toColumn(Arrays.asList(a("22", "frp1@example.com"), a("11"))));
        assertNull(ResetProtectionAccounts.toColumn(Collections.<Account>emptyList()));
        assertNull(ResetProtectionAccounts.toColumn(null));
        assertEquals(Arrays.asList(a("22", "frp1@example.com"), a("11")),
                ResetProtectionAccounts.fromColumn("[{\"id\":\"22\",\"email\":\"frp1@example.com\"},{\"id\":\"11\"}]"));
        assertEquals(Collections.emptyList(), ResetProtectionAccounts.fromColumn(null));
        assertEquals(Collections.emptyList(), ResetProtectionAccounts.fromColumn(""));
        assertEquals(Collections.emptyList(), ResetProtectionAccounts.fromColumn("[]"));
    }

    @Test
    public void readsWhatTheMigrationWrites() {
        // PostgreSQL's json_agg(json_build_object(...))::text, with its spaces.
        assertEquals(Arrays.asList(a("117234567890123456789"), a("11")),
                ResetProtectionAccounts.fromColumn("[{\"id\" : \"117234567890123456789\"}, {\"id\" : \"11\"}]"));
    }

    @Test
    public void aMalformedColumnSendsOnlyValidIds() {
        assertEquals(Arrays.asList(a("22"), a("11", "frp@example.com")), ResetProtectionAccounts.fromColumn(
                "[{\"id\":\" 22 \",\"email\":\"not an email\"},{\"id\":\"x\"},{},null,"
                        + "{\"id\":\"11\",\"email\":\"frp@example.com\",\"extra\":1},{\"id\":\"22\"}]"));
        StringBuilder twelve = new StringBuilder("[");
        for (int i = 1; i <= 12; i++) twelve.append(i == 1 ? "" : ",").append("{\"id\":\"").append(i).append("\"}");
        assertEquals(10, ResetProtectionAccounts.fromColumn(twelve.append("]").toString()).size());
        assertEquals("a value that is not JSON is none",
                Collections.emptyList(), ResetProtectionAccounts.fromColumn("22,11"));
        assertEquals(Collections.emptyList(), ResetProtectionAccounts.fromColumn("{\"id\":\"22\"}"));
        assertEquals(Collections.emptyList(), ResetProtectionAccounts.fromColumn("null"));
    }

    @Test
    public void devicesGetTheIdsOnly() {
        assertEquals(Arrays.asList("22", "11"),
                ResetProtectionAccounts.ids(Arrays.asList(a("22", "frp1@example.com"), a("11"))));
        assertEquals(Collections.emptyList(), ResetProtectionAccounts.ids(null));
    }
}
