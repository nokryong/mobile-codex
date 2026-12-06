package dev.mobilecodex.app.core;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.*;

/** Turn-scoping slice for upstream issue #123. No devices, no credentials, no network. */
public class DelegatedTurnPolicyTest {
    private static Set<String> toolNames(JSONArray tools) {
        Set<String> names = new HashSet<>();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject tool = tools.optJSONObject(i);
            if (tool != null) names.add(tool.optString("name"));
        }
        return names;
    }

    @Test public void ordinaryCatalogKeepsPhoneToolsWhileFalseModeWithholdsThem() {
        Set<String> all = toolNames(ToolCatalog.all());
        assertTrue(all.containsAll(PhoneToolCatalog.NAMES));
        assertTrue(all.containsAll(ToolCatalog.READ));
        assertTrue(all.containsAll(ToolCatalog.WRITE));

        Set<String> scoped = toolNames(ToolCatalog.allWithoutPhoneTools());
        assertTrue(scoped.containsAll(ToolCatalog.READ));
        assertTrue(scoped.containsAll(ToolCatalog.WRITE));
        for (String phone : PhoneToolCatalog.NAMES) assertFalse("false mode must withhold " + phone, scoped.contains(phone));
    }

    @Test public void falsePolicyWithholdsToolsAndKeepsNormalApproval() {
        DelegatedTurnPolicy policy = DelegatedTurnPolicy.ownerApproved(false, "local-1", "turn-1");
        for (String phone : PhoneToolCatalog.NAMES) assertTrue(toolNames(policy.dynamicTools()).toString(), !toolNames(policy.dynamicTools()).contains(phone));
        assertTrue(toolNames(policy.dynamicTools()).containsAll(ToolCatalog.READ));
        assertEquals("on-request", policy.approvalPolicy("on-request"));
        assertEquals("ask-review", policy.approvalPolicy("ask-review"));
    }

    @Test public void allowAllIsScopedToTrueOnly() {
        assertEquals("never", DelegatedTurnPolicy.ownerApproved(true, "local-1", "turn-1").approvalPolicy("on-request"));
        assertEquals("never", DelegatedTurnPolicy.ownerApproved(true, "local-1", "turn-1").approvalPolicy("never"));
        assertEquals("on-request", DelegatedTurnPolicy.ownerApproved(false, "local-1", "turn-1").approvalPolicy("on-request"));
        assertEquals("never", DelegatedTurnPolicy.ownerApproved(false, "local-1", "turn-1").approvalPolicy("never"));
        assertTrue(toolNames(DelegatedTurnPolicy.ownerApproved(true, "local-1", "turn-1").dynamicTools())
            .containsAll(PhoneToolCatalog.NAMES));
    }

    @Test public void falseModeNeverRunsPhoneCallbacks() throws Exception {
        DelegatedTurnPolicy policy = DelegatedTurnPolicy.ownerApproved(false, "local-1", "turn-1");
        for (String phone : PhoneToolCatalog.NAMES) {
            assertFalse(policy.allowsPhoneTool(phone));
            try {
                DelegatedTurnPolicy.checkPhoneToolForTurn(policy, true, "local-1", "turn-1", phone);
                fail("false mode must reject " + phone);
            } catch (java.io.IOException expected) { }
        }
        // File tools are unaffected by the delegated flag.
        assertTrue(policy.allowsPhoneTool("mobile_read"));
        DelegatedTurnPolicy.checkPhoneToolForTurn(policy, true, "local-1", "turn-1", "mobile_read");
    }

    @Test public void ordinaryChatsAreUnaffected() throws Exception {
        // Null policy (ordinary chat) with a non-delegated session keeps current behavior.
        for (String phone : PhoneToolCatalog.NAMES) {
            DelegatedTurnPolicy.checkPhoneToolForTurn(null, false, "any-local", "any-turn", phone);
        }
        DelegatedTurnPolicy.checkPhoneToolForTurn(null, false, "", "", "mobile_phone_status");
    }

    @Test public void wrongTurnAndWrongThreadAreRejected() {
        DelegatedTurnPolicy policy = DelegatedTurnPolicy.ownerApproved(true, "local-1", "turn-1");
        try { DelegatedTurnPolicy.checkPhoneToolForTurn(policy, true, "local-1", "turn-2", "mobile_phone_status"); fail(); }
        catch (java.io.IOException expected) { }
        try { DelegatedTurnPolicy.checkPhoneToolForTurn(policy, true, "local-2", "turn-1", "mobile_phone_status"); fail(); }
        catch (java.io.IOException expected) { }
        try { DelegatedTurnPolicy.checkPhoneToolForTurn(policy, true, "", "turn-1", "mobile_phone_status"); fail(); }
        catch (java.io.IOException expected) { }
        try { DelegatedTurnPolicy.checkPhoneToolForTurn(policy, true, "local-1", "", "mobile_phone_status"); fail(); }
        catch (java.io.IOException expected) { }
    }

    @Test public void exactOwningTurnIsAuthorizedWhenTrue() throws Exception {
        DelegatedTurnPolicy policy = DelegatedTurnPolicy.ownerApproved(true, "local-1", "turn-1");
        DelegatedTurnPolicy.checkPhoneToolForTurn(policy, true, "local-1", "turn-1", "mobile_phone_status");
        DelegatedTurnPolicy.checkPhoneToolForTurn(policy, true, "local-1", "turn-1", "mobile_phone_action");
    }

    @Test public void restartRefusesStaleDelegatedCallbacks() {
        // After a restart there is no live policy, but the session still carries
        // its delegation marker: phone callbacks must not run.
        try { DelegatedTurnPolicy.checkPhoneToolForTurn(null, true, "local-1", "turn-1", "mobile_phone_status"); fail(); }
        catch (java.io.IOException expected) { }
        // Non-phone tools on the same stale session stay unaffected.
        try { DelegatedTurnPolicy.checkPhoneToolForTurn(null, true, "local-1", "turn-1", "mobile_read"); }
        catch (java.io.IOException e) { fail("file tools must stay available"); }
    }

    @Test public void serverResponseVerificationOnlyEnforcesPresentFields() throws Exception {
        DelegatedTurnPolicy.verifyServerResponse(null, "never", "workspace-write");
        DelegatedTurnPolicy.verifyServerResponse(new JSONObject(), "never", "workspace-write");
        DelegatedTurnPolicy.verifyServerResponse(new JSONObject().put("approvalPolicy", "never").put("sandbox", "workspace-write"),
            "never", "workspace-write");
        try {
            DelegatedTurnPolicy.verifyServerResponse(new JSONObject().put("approvalPolicy", "on-request"), "never", "workspace-write");
            fail("approval mismatch must throw");
        } catch (java.io.IOException expected) { }
        try {
            DelegatedTurnPolicy.verifyServerResponse(new JSONObject().put("sandbox", "read-only"), "never", "workspace-write");
            fail("sandbox mismatch must throw");
        } catch (java.io.IOException expected) { }
    }
}
