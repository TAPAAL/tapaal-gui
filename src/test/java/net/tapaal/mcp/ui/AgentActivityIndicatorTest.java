package net.tapaal.mcp.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AgentActivityIndicatorTest {
    @Test
    void theHighlightFollowsTheAgentsState() {
        assertEquals(AgentActivityIndicator.Look.STOPPED, AgentActivityIndicator.look(true, true, true));
        assertEquals(AgentActivityIndicator.Look.BUSY, AgentActivityIndicator.look(false, true, false));
        assertEquals(AgentActivityIndicator.Look.CONNECTED, AgentActivityIndicator.look(false, false, true));
        assertEquals(AgentActivityIndicator.Look.IDLE, AgentActivityIndicator.look(false, false, false));
    }

    @Test
    void stopIsADarkerShadeOfThePill() {
        java.awt.Color amber = AgentActivityIndicator.Look.BUSY.background;
        java.awt.Color stop = AgentRunIndicator.shade(amber, 0.14);
        assertEquals(java.util.List.of(219, 176, 77), java.util.List.of(stop.getRed(), stop.getGreen(), stop.getBlue()));
        assertEquals(amber, AgentRunIndicator.shade(amber, 0));
    }
}
