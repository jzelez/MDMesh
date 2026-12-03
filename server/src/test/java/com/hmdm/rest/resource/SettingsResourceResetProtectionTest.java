package com.hmdm.rest.resource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdm.persistence.CommonDAO;
import com.hmdm.persistence.mapper.CommonMapper;
import com.hmdm.rest.json.ResetProtectionSettings;
import com.hmdm.rest.json.Response;
import com.hmdm.security.SecurityContext;
import com.hmdm.testsupport.Fakes;
import com.hmdm.util.ResetProtectionAccounts.Account;
import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** GET/POST /private/settings/resetProtection: the current customer's accounts, validated, stored as a JSON array. */
public class SettingsResourceResetProtectionTest {
    private final Fakes.FakeMapper<CommonMapper> mapper = new Fakes.FakeMapper<>(CommonMapper.class);
    private final SettingsResource resource = new SettingsResource(new CommonDAO(mapper.mapper, null, null), null, null);

    @After
    public void tearDown() {
        SecurityContext.release();
    }

    private static ResetProtectionSettings body(String... ids) {
        List<Account> accounts = new ArrayList<>();
        for (String id : ids) accounts.add(new Account(id, null));
        return body(accounts.toArray(new Account[0]));
    }

    private static ResetProtectionSettings body(Account... accounts) {
        return new ResetProtectionSettings(new ArrayList<>(Arrays.asList(accounts)));
    }

    private static List<Account> accounts(Response r) {
        return ((ResetProtectionSettings) r.getData()).getAccounts();
    }

    private Response post(ResetProtectionSettings body) {
        SecurityContext.init(Fakes.user(5, 4, "settings"));
        return resource.updateResetProtection(body);
    }

    @Test
    public void getReturnsTheCurrentCustomersAccountsInOrder() {
        mapper.answer("getResetProtectionAccounts", a -> "[{\"id\":\"22\",\"email\":\"frp1@example.com\"},{\"id\":\"11\"}]");
        SecurityContext.init(Fakes.user(5, 4, "settings"));
        Response r = resource.getResetProtection();
        assertEquals(Response.ResponseStatus.OK, r.getStatus());
        assertEquals(Arrays.asList(new Account("22", "frp1@example.com"), new Account("11", null)), accounts(r));
        assertEquals(4, mapper.callsTo("getResetProtectionAccounts").get(0).args[0]);
    }

    @Test
    public void theBodyIsAListOfIdAndEmail() throws Exception {
        ObjectMapper json = new ObjectMapper();
        ResetProtectionSettings in = json.readValue(
                "{\"accounts\":[{\"id\":\"22\",\"email\":\"frp1@example.com\"},{\"id\":\"11\",\"email\":null}]}",
                ResetProtectionSettings.class);
        assertEquals(Arrays.asList(new Account("22", "frp1@example.com"), new Account("11", null)), in.getAccounts());
        assertEquals("{\"accounts\":[{\"id\":\"22\",\"email\":\"frp1@example.com\"},{\"id\":\"11\"}]}",
                json.writeValueAsString(in));
    }

    @Test
    public void getWithNoneIsAnEmptyList() {
        SecurityContext.init(Fakes.user(5, 4, "settings"));
        Response r = resource.getResetProtection();
        assertEquals(Collections.emptyList(), accounts(r));
    }

    @Test
    public void postTrimsDropsBlankIdsAndRepeatsAndStoresAJsonArray() {
        Response r = post(body(new Account(" 22", " frp1@example.com "), new Account("", "x@example.com"),
                new Account("11", " "), new Account("22 ", "frp2@example.com")));
        assertEquals(Response.ResponseStatus.OK, r.getStatus());
        assertEquals(Arrays.asList(new Account("22", "frp1@example.com"), new Account("11", null)), accounts(r));
        List<Fakes.Call> saves = mapper.callsTo("saveResetProtectionAccounts");
        assertEquals(1, saves.size());
        assertEquals(4, saves.get(0).args[0]);
        assertEquals("[{\"id\":\"22\",\"email\":\"frp1@example.com\"},{\"id\":\"11\"}]", saves.get(0).args[1]);
    }

    @Test
    public void anEmptyListClears() {
        assertEquals(Response.ResponseStatus.OK, post(body("", " ")).getStatus());
        assertNull(mapper.callsTo("saveResetProtectionAccounts").get(0).args[1]);
    }

    @Test
    public void aMalformedIdOrEmailIsRefusedAndNothingSaved() {
        for (ResetProtectionSettings bad : Arrays.asList(body("11", "user@example.com"),
                body("1234567890123456789012345678901"), body("-5"), body(new Account("11", "frp.example.com")),
                body(new Account("11", "a@b@example.com")), body(new Account("11", "a b@example.com")),
                new ResetProtectionSettings(), null)) {
            Response r = post(bad);
            assertEquals(Response.ResponseStatus.ERROR, r.getStatus());
            assertEquals("error.settings.resetProtection.invalid", r.getMessage());
        }
        assertTrue(mapper.callsTo("saveResetProtectionAccounts").isEmpty());
    }

    @Test
    public void moreThanTenIsRefused() {
        assertEquals(Response.ResponseStatus.ERROR, post(body("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11"))
                .getStatus());
        assertEquals(Response.ResponseStatus.OK, post(body("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "1"))
                .getStatus());
    }

    @Test
    public void getNeedsTheSettingsPermission() {
        SecurityContext.init(Fakes.user(5, 4, "configurations"));
        Response r = resource.getResetProtection();
        assertEquals(Response.PERMISSION_DENIED().getMessage(), r.getMessage());
        assertTrue(mapper.callsTo("getResetProtectionAccounts").isEmpty());
    }

    @Test
    public void postNeedsTheSettingsPermission() {
        SecurityContext.init(Fakes.user(5, 4, "configurations"));
        Response r = resource.updateResetProtection(body("11"));
        assertEquals(Response.PERMISSION_DENIED().getMessage(), r.getMessage());
        assertTrue(mapper.callsTo("saveResetProtectionAccounts").isEmpty());
    }
}
