package net.tapaal;

import java.awt.Dimension;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.prefs.BackingStoreException;

import org.jdesktop.swingx.MultiSplitLayout.Split;
import pipe.gui.Constants;


import dk.aau.cs.model.tapn.simulation.DelayMode;
import dk.aau.cs.model.tapn.simulation.ManualDelayMode;
import dk.aau.cs.model.tapn.simulation.RandomDelayMode;
import dk.aau.cs.model.tapn.simulation.ShortestDelayMode;

public class Preferences {
	/**
	 * System property naming the preferences node to use instead of the version-specific default,
	 * e.g. {@code -Dtapaal.prefs.node=tapaal-test}. It is resolved under {@code java.util.prefs.Preferences.userRoot()}.
	 * It is read once, when the singleton is created, so it must be set before the first {@link #getInstance()}.
	 * Tests use it so they never touch the user's real settings.
	 */
	public static final String NODE_PROPERTY = "tapaal.prefs.node";
	public static final int DEFAULT_AGENT_PORT = 7347;

	private static Preferences instance = null;
	private static java.util.prefs.Preferences pref;
	/** The agent endpoint settings; not version specific, so the token survives upgrading TAPAAL. */
	private static java.util.prefs.Preferences agentPref;

	protected Preferences() {
		// Exists only to defeat instantiation.
		String override = System.getProperty(NODE_PROPERTY);
		if (override != null && !override.isBlank()) {
			pref = java.util.prefs.Preferences.userRoot().node(override);
			agentPref = pref.node("agent");
		} else {
			pref = java.util.prefs.Preferences.userNodeForPackage(this.getClass());
			agentPref = pref.node("agent");
			// Set subtree to version specific node
			pref = pref.node(pref.absolutePath() + TAPAAL.VERSION);
		}
	}

	public void clear(){
		try {
			pref.clear();
			agentPref.clear();
		} catch (BackingStoreException e) {
			e.printStackTrace();
		}
	}

	public static Preferences getInstance() {
		if (instance == null) {
			instance = new Preferences();
		}
		return instance;
	}

	public String getVerifytaLocation() {

		return pref.get("verifyta.location", "");
	}

	public void setVerifytaLocation(String location) {
		final String key = "verifyta.location";

		if (location == null || location.equals("")) {
			pref.remove(key);
		} else {
			pref.put("verifyta.location", location);
		}
	}

	public String getVerifytapnLocation() {
		return pref.get("verifytapn.location", "");
	}

	public void setVerifytapnLocation(String location) {
		final String key = "verifytapn.location";

		if (location == null || location.equals("")) {
			pref.remove(key);
		} else {
			pref.put(key, location);   
		}
	}

	public String getVerifydtapnLocation() {
		return pref.get("dverifytapn.location", "");
	}

	public void setVerifydtapnLocation(String location) {
		final String key = "dverifytapn.location";

		if (location == null || location.equals("")) {
			pref.remove(key);
		} else {
			pref.put(key, location);   
		}
	}
	
	public String getVerifypnLocation() {
		return pref.get("verifypn.location", "");
	}

	public void setVerifypnLocation(String location) {
		final String key = "verifypn.location";

		if (location == null || location.equals("")) {
			pref.remove(key);
		} else {
			pref.put(key, location);   
		}
	}

	public String getLatestVersion() {
		return pref.get("tapaal.latestVersion", "");
	}

	public void setLatestVersion(String version) {
		final String key = "tapaal.latestVersion";

		if (version == null || version.equals("")) {
			pref.remove(key);
		} else {
			pref.put(key, version);   
		}
	}

	/* Workspace */
	//General
	public void setShowToolTips(boolean show){
		pref.putBoolean("showToolTips", show);
	}

	public boolean getShowToolTips(){
		return pref.getBoolean("showToolTips", true);
	}

	public void setShowTokenAge(boolean show){
		pref.putBoolean("showTokenAge", show);
	}

	public boolean getShowTokenAge(){
		return pref.getBoolean("showTokenAge", true);
	}

	public void setUiScale(int scale) {
		pref.putInt("uiScale", scale);
	}

	public int getUiScale() {
		return pref.getInt("uiScale", Constants.UI_SCALE_DEFAULT);
	}

	public void setWindowSize(Dimension size) {
		try {
			saveSerilizableObject("appSize", size);
		} catch (Exception e){
			System.err.println("Something went wrong - couldn't save the app size");
		}
	}

	public Dimension getWindowSize(){
		try {
			return (Dimension)getSerilizableObject("appSize");
		} catch (Exception e){
			System.err.println("Something went wrong - couldn't load the appSize");
			return null;
		}
	}

	//Queries
	public void setAdvancedQueryView(boolean advanced) {
		pref.putBoolean("queryAdvanced", advanced);
	}

	public boolean getAdvancedQueryView(){
		return pref.getBoolean("queryAdvanced", false);
	}

	//Editor
	public void setShowComponents(boolean show){
		pref.putBoolean("componentsPanel", show);
	}

	public boolean getShowComponents(){
		return pref.getBoolean("componentsPanel", true);
	}

    public void setShowSharedPT(boolean show){
        pref.putBoolean("sharedPTPanel", show);
    }

    public boolean getShowSharedPT(){
        return pref.getBoolean("sharedPTPanel", true);
    }


    public void setShowQueries(boolean show){
		pref.putBoolean("QueriesPanel", show);
	}

	public boolean getShowQueries(){
		return pref.getBoolean("QueriesPanel", true);
	}

	public void setShowConstants(boolean show){
		pref.putBoolean("constantPanel", show);
	}

	public boolean getShowConstants(){
		return pref.getBoolean("constantPanel", true);
	}

    public void setShowColoredTokens(boolean show){
        pref.putBoolean("coloredTokens", show);
    }

    public boolean getShowColoredTokens(){
        return pref.getBoolean("coloredTokens", true);
    }

	public void setEditorModelRoot(Split modelRoot){
		try {
			saveSerilizableObject("editorModelRoot", modelRoot);
		} catch (IOException e) {
			System.err.println("Something went wrong couldn't save editorResizings");
		}
	}

	public Split getEditorModelRoot(){
		Split result = null;
		try {
			result =  (Split)getSerilizableObject("editorModelRoot");
		} catch (Exception e) {
			System.err.println("Something went wrong didn't load editorResizings");
		}
		return result;
	}

	//Simulator
	public void setShowEnabledTrasitions(boolean show){
		pref.putBoolean("enabledTransitionsPanel", show);
	}

	public boolean getShowEnabledTransitions(){
		return pref.getBoolean("enabledTransitionsPanel", true);
	}

	public void setShowDelayEnabledTransitions(boolean show){
		pref.putBoolean("delayEnabledTransitions", show);
	}

	public boolean getShowDelayEnabledTransitions(){
		return pref.getBoolean("delayEnabledTransitions", true);
	}
	
	public void setDelayEnabledTransitionGranularity(BigDecimal granularity){
		pref.put("delayEnabledTransitionGranularity", granularity.toString());
	}
	
	public BigDecimal getDelayEnabledTransitionGranularity(){
		return new BigDecimal(pref.get("delayEnabledTransitionGranularity", "0.1"));
		
	}
	
	public void setDelayEnabledTransitionDelayMode(DelayMode delayMode){
		if (delayMode instanceof ManualDelayMode) {
			pref.putInt("delayEnabledTransitionDelayMode", 0);
		} else if (delayMode instanceof RandomDelayMode) {
			pref.putInt("delayEnabledTransitionDelayMode", 1);
		} else if (delayMode instanceof ShortestDelayMode) {
			pref.putInt("delayEnabledTransitionDelayMode", 2);
		} else {
			throw new IllegalArgumentException("Can only save ManualDelayMode, RandomDelayMode and ShortestDelayMode");
		}
	}
	
	public DelayMode getDelayEnabledTransitionDelayMode(){
		switch (pref.getInt("delayEnabledTransitionDelayMode", 2)) {
		case 0: return ManualDelayMode.getInstance();
		case 1: return RandomDelayMode.getInstance();
		case 2: return ShortestDelayMode.getInstance();
		default:
			throw new RuntimeException();
		}
	}
	
	public void setDelayEnabledTransitionIsRandomTransition(boolean isRandomTransition){
		pref.putBoolean("delayEnabledTransitionRandomTransition", isRandomTransition);
	}
	
	public boolean getDelayEnabledTransitionIsRandomTransition() {
		return pref.getBoolean("delayEnabledTransitionRandomTransition", false);
	}

	public void setSimulatorModelRoot(Split model){
		if (model == null) return;
		try {
			saveSerilizableObject("simulatorModelRoot", model);
		} catch (IOException e) {
			System.err.println("Something went wrong couldn't save simulatorResizings");
		}
	}

	public Split getSimulatorModelRoot(){
		Split result = null;
		try {
			result =  (Split)getSerilizableObject("simulatorModelRoot");
		} catch (Exception e) {
			System.err.println("Something went wrong didn't load simulatorResizings");
		}
		return result;
	}

	//Drawing surface
	public void setShowZeroInfIntervals(boolean show){
		pref.putBoolean("showZeroInfIntervals", show);
	}

	public boolean getShowZeroInfIntervals(){
		return pref.getBoolean("showZeroInfIntervals", true);
	}
	
	//Show dialogs
	public void setShowPNMLWarning(boolean show){
		pref.putBoolean("showPNMLWarning", show);
	}
	
	public boolean getShowPNMLWarning(){
		return pref.getBoolean("showPNMLWarning", true);
	}


	//Agent endpoint (MCP)
	public void setAgentEndpointEnabled(boolean enabled) {
		agentPref.putBoolean("agentEndpoint.enabled", enabled);
	}

	public boolean getAgentEndpointEnabled() {
		return agentPref.getBoolean("agentEndpoint.enabled", false);
	}

	public void setAgentPort(int port) {
		agentPref.putInt("agentEndpoint.port", port);
	}

	public int getAgentPort() {
		return agentPref.getInt("agentEndpoint.port", DEFAULT_AGENT_PORT);
	}

	/** The agent chosen in Tools > Connect an AI agent (an AgentSetup name), or "" if none was chosen yet. */
	public String getAgentClient() {
		return agentPref.get("agentEndpoint.client", "");
	}

	public void setAgentClient(String client) {
		agentPref.put("agentEndpoint.client", client);
	}

	/** Whether Open AI agent runs the agent in TAPAAL's chat panel (true) or in a terminal (false, the default). */
	public boolean getAgentRunsInChat() {
		return "chat".equals(agentPref.get("agentChat.runIn", "terminal"));
	}

	public void setAgentRunsInChat(boolean chat) {
		agentPref.put("agentChat.runIn", chat ? "chat" : "terminal");
	}

	/** Whether the chat panel is docked right of the selected net (true, the default) or floats in its own window. */
	public boolean getAgentChatDocked() {
		return !"floating".equals(agentPref.get("agentChat.place", "docked"));
	}

	public void setAgentChatDocked(boolean docked) {
		agentPref.put("agentChat.place", docked ? "docked" : "floating");
	}

	/** The ACP command the user set for the agent {@code client} (an AgentSetup name), or "" for its default. */
	public String getAgentAcpCommand(String client) {
		return agentPref.get("agentChat.command." + client, "");
	}

	/** Saves the ACP command for {@code client}; "" (or null) goes back to its default. */
	public void setAgentAcpCommand(String client, String command) {
		if (command == null || command.isBlank()) {
			agentPref.remove("agentChat.command." + client);
		} else {
			agentPref.put("agentChat.command." + client, command.strip());
		}
	}

	/** Whether the chat panel refuses the agent's requests to change files or run commands (default on). */
	public boolean getAgentRefusesChanges() {
		return agentPref.getBoolean("agentChat.refuseChanges", true);
	}

	public void setAgentRefusesChanges(boolean refuse) {
		agentPref.putBoolean("agentChat.refuseChanges", refuse);
	}

	/** The bearer token agents must send. Created and saved on first use. */
	public synchronized String getAgentToken() {
		String token = agentPref.get("agentEndpoint.token", "");
		if (token.isEmpty()) {
			token = regenerateAgentToken();
		}
		return token;
	}

	/** Replaces the bearer token with a new random one, saves it and returns it. Agents using the old token are locked out. */
	public synchronized String regenerateAgentToken() {
		byte[] bytes = new byte[32];
		new SecureRandom().nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		agentPref.put("agentEndpoint.token", token);
		return token;
	}

	//Helper functions
	private void saveSerilizableObject(String key, Serializable o) throws IOException{
		if (o == null) {
			throw new NullPointerException();
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ObjectOutputStream oos = new ObjectOutputStream(out);

		//Serialize object
		oos.writeObject(o);
		oos.close();

		pref.putByteArray(key, out.toByteArray());
	}

	private Object getSerilizableObject(String key) throws ClassNotFoundException, IOException{
		byte[] model = pref.getByteArray(key, null);
		if (model == null) {
			return null;
		}
		Object object;

		ByteArrayInputStream in = new ByteArrayInputStream(model);
		ObjectInputStream ois = new ObjectInputStream(in);

		//Read in the model
		object = ois.readObject();
		ois.close();

		return object;
	}

    public void setFileBrowserLocation(String location){
        final String key = "file.location";

        if (location == null || location.equals("")) {
            pref.remove(key);
        } else {
            pref.put(key, location);
        }
    }

    public String getFileBrowserLocation() {
        return pref.get("file.location", null);
    }
}
