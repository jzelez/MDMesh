package com.hmdm.rest.resource.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmdm.persistence.UnsecureDAO;
import com.hmdm.persistence.domain.AgentCommand;
import com.hmdm.persistence.domain.Application;
import com.hmdm.persistence.domain.Configuration;
import com.hmdm.persistence.domain.Device;
import com.hmdm.persistence.domain.ManagedAppPermission;
import com.hmdm.rest.json.agent.DesiredAppPermissions;
import com.hmdm.rest.json.agent.DesiredConfig;
import com.hmdm.testsupport.Fakes;
import com.hmdm.util.DesiredConfigBuilder;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Factory reset protection is a section only agents with policy.factoryResetProtection get. Any other device gets the
 * document without it, under that document's revision, and counts as in sync: the console marks it instead.
 */
public class ConfigReconcilerResetProtectionTest {
    private static final class FakeUnsecureDAO extends UnsecureDAO {
        final Configuration configuration = new Configuration();
        List<String> accounts = new ArrayList<>();
        final List<Integer> accountReads = new ArrayList<>();

        FakeUnsecureDAO() {
            super(null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                    "/tmp", 0, "com.mdmesh.agent");
            configuration.setId(7);
            configuration.setCustomerId(3);
        }

        @Override public Configuration getConfigurationById(Integer id) { return configuration; }
        @Override public List<Application> getPlainConfigurationAppsOptimized(Integer id) { return Collections.emptyList(); }
        @Override public List<ManagedAppPermission> getManagedAppPermissions(Integer id) { return null; }
        @Override public List<String> getResetProtectionAccountIds(int customerId) {
            accountReads.add(customerId);
            return accounts;
        }
    }

    private final FakeUnsecureDAO dao = new FakeUnsecureDAO();
    private final ConfigReconciler reconciler = new ConfigReconciler(dao, null, Fakes.noExtensionPoints());

    private static final Set<String> OLD_AGENT = Collections.singleton(DesiredConfigBuilder.CAPABILITY);
    private static final Set<String> FRP_AGENT = new HashSet<>(Arrays.asList(
            DesiredConfigBuilder.CAPABILITY, DesiredConfigBuilder.RESET_PROTECTION_CAPABILITY));

    private static Device device() {
        Device device = new Device();
        device.setConfigurationId(7);
        return device;
    }

    @Test
    public void onSendsTheCustomersAccountsToAnAgentThatCanApplyThem() {
        dao.configuration.setFactoryResetProtection("on");
        dao.accounts = Arrays.asList("117234567890123456789", "109876543210987654321");
        DesiredConfig doc = reconciler.currentDocument(device(), FRP_AGENT);
        assertEquals(dao.accounts, doc.getFactoryResetProtection().getAccounts());
        assertEquals(Collections.singletonList(3), dao.accountReads);
        assertEquals(doc.getRevision(), reconciler.currentRevision(device(), FRP_AGENT));
        assertFalse(ConfigReconciler.resetProtectionNotEnforced(reconciler.statusDocument(device()), FRP_AGENT));
    }

    @Test
    public void aQueuedDocumentGoesWithoutTheSectionOnceTheDeviceStopsAdvertisingIt() throws Exception {
        dao.configuration.setFactoryResetProtection("on");
        dao.accounts = Collections.singletonList("117234567890123456789");
        AgentCommand queued = new AgentCommand();
        queued.setType(DesiredConfigBuilder.COMMAND_TYPE);
        queued.setPayload(DesiredConfigBuilder.toPayloadJson(reconciler.currentDocument(device(), FRP_AGENT)));

        assertEquals(queued.getPayload(), ConfigReconciler.forDelivery(queued, FRP_AGENT));
        JsonNode delivered = new ObjectMapper().readTree(ConfigReconciler.forDelivery(queued, OLD_AGENT));
        assertFalse(delivered.has("factoryResetProtection"));
        // The revision of what the device gets: the one it reports back, and the one its sync status expects.
        assertEquals(reconciler.currentDocument(device(), OLD_AGENT).getRevision(), delivered.get("revision").asText());
        assertEquals(reconciler.currentRevision(device(), OLD_AGENT), delivered.get("revision").asText());
    }

    @Test
    public void otherCommandsAreDeliveredAsQueued() {
        AgentCommand wipe = new AgentCommand();
        wipe.setType("device.wipe");
        wipe.setPayload("{\"factoryResetProtection\":1}");
        assertEquals(wipe.getPayload(), ConfigReconciler.forDelivery(wipe, OLD_AGENT));
    }

    @Test
    public void onlyAnAgentWithTheTokenManagesIt() {
        assertTrue(ConfigReconciler.managesResetProtection(FRP_AGENT));
        assertFalse(ConfigReconciler.managesResetProtection(OLD_AGENT));
    }

    @Test
    public void aSettingsChangeIsANewRevision() {
        dao.configuration.setFactoryResetProtection("on");
        dao.accounts = Collections.singletonList("117234567890123456789");
        String before = reconciler.currentDocument(device(), FRP_AGENT).getRevision();
        dao.accounts = Arrays.asList("117234567890123456789", "109876543210987654321");
        assertNotEquals(before, reconciler.currentDocument(device(), FRP_AGENT).getRevision());
    }

    @Test
    public void anAgentWithoutTheTokenGetsTheDocumentWithoutItAndIsInSync() {
        dao.configuration.setFactoryResetProtection("on");
        dao.accounts = Collections.singletonList("117234567890123456789");
        DesiredConfig sent = reconciler.currentDocument(device(), OLD_AGENT);
        assertNull(sent.getFactoryResetProtection());
        assertEquals(DesiredConfigBuilder.revision(sent), sent.getRevision());

        // Skipped silently: unlike app permissions with rules, the device shows in sync with what it gets.
        assertEquals(sent.getRevision(), reconciler.currentRevision(device(), OLD_AGENT));
        DesiredConfig status = reconciler.statusDocument(device());
        assertTrue(ConfigReconciler.resetProtectionNotEnforced(status, OLD_AGENT));
        assertEquals("statusRevision leaves the document as it was",
                Collections.singletonList("117234567890123456789"), status.getFactoryResetProtection().getAccounts());
        assertNotEquals(status.getRevision(), sent.getRevision());
    }

    @Test
    public void offIsSentAsAnEmptyListAndNeverMarkedNotEnforced() {
        dao.configuration.setFactoryResetProtection("off");
        dao.accounts = Collections.singletonList("117234567890123456789");
        DesiredConfig doc = reconciler.currentDocument(device(), FRP_AGENT);
        assertEquals(Collections.emptyList(), doc.getFactoryResetProtection().getAccounts());
        assertTrue("off needs no accounts", dao.accountReads.isEmpty());
        assertEquals(reconciler.currentDocument(device(), OLD_AGENT).getRevision(),
                reconciler.currentRevision(device(), OLD_AGENT));
        assertFalse(ConfigReconciler.resetProtectionNotEnforced(reconciler.statusDocument(device()), OLD_AGENT));
    }

    @Test
    public void notManagedOrOnWithoutAccountsKeepsTheRevisionForEveryAgent() {
        String unmanaged = reconciler.currentDocument(device(), FRP_AGENT).getRevision();
        assertTrue("not managed reads no accounts", dao.accountReads.isEmpty());
        assertEquals(unmanaged, reconciler.currentDocument(device(), OLD_AGENT).getRevision());

        dao.configuration.setFactoryResetProtection("on");
        DesiredConfig doc = reconciler.currentDocument(device(), FRP_AGENT);
        assertNull(doc.getFactoryResetProtection());
        assertEquals(unmanaged, doc.getRevision());
        assertFalse(ConfigReconciler.resetProtectionNotEnforced(reconciler.statusDocument(device()), OLD_AGENT));
    }

    @Test
    public void appPermissionRulesStillHoldBackAnAgentThatSkipsBoth() {
        dao.configuration.setFactoryResetProtection("on");
        dao.accounts = Collections.singletonList("117234567890123456789");
        DesiredConfig status = reconciler.statusDocument(device());
        status.setAppPermissions(Collections.emptyList());
        assertEquals("no rules: in sync with the document without both sections",
                reconciler.currentDocument(device(), OLD_AGENT).getRevision(),
                ConfigReconciler.statusRevision(status, OLD_AGENT));
        DesiredAppPermissions rule = new DesiredAppPermissions();
        rule.setPackageName("com.acme.pos");
        status.setAppPermissions(Collections.singletonList(rule));
        assertEquals("rules it can't apply: never in sync", status.getRevision(),
                ConfigReconciler.statusRevision(status, OLD_AGENT));
    }

    @Test
    public void noDocumentIsNotMarked() {
        assertFalse(ConfigReconciler.resetProtectionNotEnforced(null, OLD_AGENT));
    }
}
