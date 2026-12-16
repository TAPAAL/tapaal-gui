package net.tapaal;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreferencesAgentTest {
    @BeforeAll
    static void useTestNode() {
        // build.gradle sets this; set it here too so running the test elsewhere never touches real settings.
        if (System.getProperty(Preferences.NODE_PROPERTY) == null) {
            System.setProperty(Preferences.NODE_PROPERTY, "tapaal-test");
        }
        Preferences.getInstance().clear();
    }

    @AfterAll
    static void cleanUp() {
        Preferences.getInstance().clear();
    }

    @Test
    void defaults() {
        assertFalse(Preferences.getInstance().getAgentEndpointEnabled());
        assertEquals(7347, Preferences.getInstance().getAgentPort());
    }

    @Test
    void settingsRoundTrip() {
        Preferences p = Preferences.getInstance();
        p.setAgentEndpointEnabled(true);
        p.setAgentPort(8123);
        assertTrue(p.getAgentEndpointEnabled());
        assertEquals(8123, p.getAgentPort());
        p.setAgentEndpointEnabled(false);
        p.setAgentPort(Preferences.DEFAULT_AGENT_PORT);
    }

    @Test
    void tokenIsGeneratedOnceAndCanBeRegenerated() {
        Preferences p = Preferences.getInstance();
        String token = p.getAgentToken();
        assertTrue(token.matches("[A-Za-z0-9_-]{43}"), token); // 32 bytes, base64url without padding
        assertEquals(token, p.getAgentToken());
        String fresh = p.regenerateAgentToken();
        assertNotEquals(token, fresh);
        assertEquals(fresh, p.getAgentToken());
    }

    @Test
    void agentSettingsLiveInTheVersionIndependentAgentNodeAndAreCleared() throws Exception {
        Preferences p = Preferences.getInstance();
        String token = p.getAgentToken();
        p.setAgentPort(8124);
        java.util.prefs.Preferences node = java.util.prefs.Preferences.userRoot().node(System.getProperty(Preferences.NODE_PROPERTY));
        java.util.prefs.Preferences agent = node.node("agent");
        assertEquals(token, agent.get("agentEndpoint.token", ""));
        assertEquals(8124, agent.getInt("agentEndpoint.port", 0));
        assertEquals("", node.get("agentEndpoint.token", ""), "not in the main (version specific) node");

        p.clear();
        assertEquals("", agent.get("agentEndpoint.token", ""), "clearing all preferences clears the agent settings too");
        assertEquals(Preferences.DEFAULT_AGENT_PORT, p.getAgentPort());
        assertNotEquals(token, p.getAgentToken());
    }
}
