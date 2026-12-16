package net.tapaal.gui;

import dk.aau.cs.debug.Logger;
import dk.aau.cs.util.Require;
import net.tapaal.gui.petrinet.dialog.BatchProcessingDialog;
import net.tapaal.gui.petrinet.smartdraw.SmartDrawDialog;
import net.tapaal.resourcemanager.ResourceManager;
import dk.aau.cs.model.tapn.simulation.ShortestDelayMode;
import dk.aau.cs.verification.UPPAAL.Verifyta;
import dk.aau.cs.verification.VerifyTAPN.VerifyTAPN;
import dk.aau.cs.verification.VerifyTAPN.VerifyDTAPN;
import net.tapaal.Preferences;
import net.tapaal.TAPAAL;
import net.tapaal.mcp.server.McpServerController;
import net.tapaal.mcp.ui.AgentChat;
import net.tapaal.mcp.ui.ConnectAgentDialog;
import net.tapaal.helpers.Reference.MutableReference;
import net.tapaal.versioncheck.VersionChecker;
import net.tapaal.gui.petrinet.animation.DelayEnabledTransitionControl;
import pipe.gui.GuiFrame;
import pipe.gui.TAPAALGUI;
import pipe.gui.petrinet.animation.SimulationControl;
import net.tapaal.gui.petrinet.verification.EngineDialogPanel;
import net.tapaal.gui.petrinet.dialog.NewTAPNPanel;
import net.tapaal.gui.petrinet.dialog.QueryDialog;
import pipe.gui.petrinet.PetriNetTab;
import pipe.gui.swingcomponents.filebrowser.FileBrowser;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.lang.UnsupportedOperationException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class GuiFrameController implements GuiFrameControllerActions{

    final GuiFrame guiFrameDirectAccess; //XXX - while refactoring should only use guiFrameActions
    final GuiFrameActions guiFrame;
    private final ArrayList<PetriNetTab> tabs = new ArrayList<>();

    final MutableReference<TabActions> currentTab = new MutableReference<>();

    public GuiFrameController(GuiFrame appGui) {
        super();

        guiFrame = appGui;
        guiFrameDirectAccess = appGui;

        loadPreferences();
        appGui.registerController(this, currentTab);
    }

    //XXX should be private and should prop. live in controllers not GUI, tmp while refactoring //kyrke 2019-11-05
    boolean showComponents = true;
    boolean showSharedPT = true;
    boolean showConstants = true;
    boolean showColoredTokens = true;
    boolean showQueries = true;
    boolean showEnabledTransitions = true;
    boolean showDelayEnabledTransitions = true;
    private boolean showToolTips = true;
    private boolean showZeroToInfinityIntervals = true;
    private boolean showTokenAge = true;

    public List<PetriNetTab> getTabs() {
        return Collections.unmodifiableList(tabs);
    }

    private void loadPreferences() {
        Preferences prefs = Preferences.getInstance();

        QueryDialog.setAdvancedView(prefs.getAdvancedQueryView());
        PetriNetTab.setEditorModelRoot(prefs.getEditorModelRoot());
        PetriNetTab.setSimulatorModelRoot(prefs.getSimulatorModelRoot());

        showComponents = prefs.getShowComponents();
        guiFrame.setShowComponentsSelected(showComponents);

        showSharedPT = prefs.getShowSharedPT();
        guiFrame.setShowSharedPTSelected(showSharedPT);

        showQueries = prefs.getShowQueries();
        guiFrame.setShowQueriesSelected(showQueries);

        showConstants = prefs.getShowConstants();
        guiFrame.setShowConstantsSelected(showConstants);

        showColoredTokens = prefs.getShowColoredTokens();
        guiFrame.setShowColoredTokensSelected(showColoredTokens);

        showEnabledTransitions = prefs.getShowEnabledTransitions();
        guiFrame.setShowEnabledTransitionsSelected(showEnabledTransitions);

        showDelayEnabledTransitions = prefs.getShowDelayEnabledTransitions();
        guiFrame.setShowDelayEnabledTransitionsSelected(showDelayEnabledTransitions);

        DelayEnabledTransitionControl.setDefaultDelayMode(prefs.getDelayEnabledTransitionDelayMode());
        DelayEnabledTransitionControl.setDefaultGranularity(prefs.getDelayEnabledTransitionGranularity());
        SimulationControl.setDefaultIsRandomTransition(prefs.getDelayEnabledTransitionIsRandomTransition());

        showToolTips = prefs.getShowToolTips();
        setDisplayToolTips(showToolTips);
        guiFrame.setShowToolTipsSelected(showToolTips);

        showZeroToInfinityIntervals = prefs.getShowZeroInfIntervals();
        guiFrame.setShowZeroToInfinityIntervalsSelected(showZeroToInfinityIntervals);

        showTokenAge = prefs.getShowTokenAge();
        guiFrame.setShowTokenAgeSelected(showTokenAge);

        guiFrame.setWindowSize(prefs.getWindowSize());
    }

    public void setEnableSidepanel(PetriNetTab tab) {
        Preferences prefs = Preferences.getInstance();
        tab.showComponents(prefs.getShowComponents());
        tab.showSharedPT(prefs.getShowSharedPT());
        tab.showQueries(prefs.getShowQueries());
        tab.showConstantsPanel(prefs.getShowConstants());
        tab.showDelayEnabledTransitions(prefs.getShowDelayEnabledTransitions());
    }

    @Override
    public void openTab(PetriNetTab tab) {
        tabs.add(tab);
        tab.setSafeGuiFrameActions(guiFrameDirectAccess);
        tab.setGuiFrameControllerActions(this);

        guiFrame.attachTabToGuiFrame(tab);
        guiFrame.changeToTab(tab);
        //XXX fixes an issue where on first open of a net the time intervals are not shown
        tab.drawingSurface().repaintAll();
    }

    //If needed, add boolean forceClose, where net is not checkedForSave and just closed
    //XXX 2018-05-23 kyrke, implementation close to undoAddTab, needs refactoring
    @Override
    public void closeTab(PetriNetTab tab) {
        if(tab != null) {
            boolean closeNet = true;
            if (tab.getNetChanged() || conversationNotSaved(tab)) {
                closeNet = showSavePendingChangesDialog(tab);
            }

            if (closeNet) {
                detachTab(tab);
            }
        }

    }

    /** Closes a tab that has no unsaved changes, without asking anything (for the MCP server, which never saves). */
    public void closeUnchangedTab(PetriNetTab tab) {
        Require.that(!tab.getNetChanged(), "the tab has unsaved changes");
        detachTab(tab);
    }

    private void detachTab(PetriNetTab tab) {
        tab.setSafeGuiFrameActions(null);
        tab.setGuiFrameControllerActions(null);
        //Close the gui part first, else we get an error bug #826578
        guiFrame.detachTabFromGuiFrame(tab);
        tabs.remove(tab);
    }

    //TODO: 2018-05-07 //kyrke Create CloseTab function, used to close a tab
    //XXX: Temp solution to call getCurrentTab to get new new selected tab (should use index) --kyrke 2019-07-08
    @Override
    public void changeToTab(PetriNetTab tab) {

        //De-register old model
        currentTab.ifPresent(t -> t.setApp(null));

        //Set current tab
        currentTab.setReference(tab);

        guiFrame.changeToTab(tab);

        currentTab.ifPresent(t -> t.setApp(guiFrame));
        guiFrame.setTitle(currentTab.map(TabActions::getTabTitle).orElse(null));

    }

    @Override
    public void clearPreferences() {
        // The agent endpoint's token and settings are cleared too, so agents must not stay connected
        McpServerController.getInstance().stop();
        // Clear persistent storage
        Preferences.getInstance().clear();
        ConnectAgentDialog.refreshFromPreferences();
        // A running chat agent was started with the old token and settings
        AgentChat.settingsChanged();
        // Engines reset individually to remove preferences for already setup engines
        Verifyta.reset();
        VerifyTAPN.reset();
        VerifyDTAPN.reset();
    }

    @Override
    public void showEngineDialog() {
        new EngineDialogPanel().showDialog();
    }

    //XXX: should properly not have address as argument, make one function per page
    @Override
    public void openURL(String address) {
        showInBrowser(address);
    }

    @Override
    public void showNewPNDialog() {
        NewTAPNPanel.showNewTapnPanel(guiFrameDirectAccess);
    }

    @Override
    public void saveWorkspace() {
        Preferences prefs = Preferences.getInstance();

        prefs.setAdvancedQueryView(QueryDialog.getAdvancedView());
        prefs.setEditorModelRoot(PetriNetTab.getEditorModelRoot());
        prefs.setSimulatorModelRoot(PetriNetTab.getSimulatorModelRoot());
        prefs.setWindowSize(guiFrameDirectAccess.getSize());

        prefs.setShowComponents(showComponents);
        prefs.setShowSharedPT(showSharedPT);
        prefs.setShowQueries(showQueries);
        prefs.setShowConstants(showConstants);
        prefs.setShowColoredTokens(showColoredTokens);

        prefs.setShowEnabledTrasitions(showEnabledTransitions);
        prefs.setShowDelayEnabledTransitions(showDelayEnabledTransitions);
        prefs.setShowTokenAge(guiFrameDirectAccess.showTokenAge());
        prefs.setDelayEnabledTransitionDelayMode(DelayEnabledTransitionControl.getDefaultDelayMode());
        prefs.setDelayEnabledTransitionGranularity(DelayEnabledTransitionControl.getDefaultGranularity());
        prefs.setDelayEnabledTransitionIsRandomTransition(SimulationControl.isRandomTransition());

        JOptionPane.showMessageDialog(guiFrameDirectAccess,
        "The workspace has now been saved into your preferences.\n"
                + "It will be used as the initial workspace next time you run the tool.",
        "Workspace Saved", JOptionPane.INFORMATION_MESSAGE);
    }

    @Override
    public void checkForUpdate() {
        checkForUpdate(true);
    }

    @Override
    public void showAbout() {
        StringBuilder buffer = new StringBuilder("About " + TAPAAL.getProgramName());
        buffer.append("\n\n");
        buffer.append("TAPAAL is a tool for editing, simulation and verification of P/T and timed-arc Petri nets.\n");
        buffer.append("The GUI is based on PIPE2: http://pipe2.sourceforge.net/\n\n");
        buffer.append("License information and more is available at: www.tapaal.net\n\n");

        buffer.append("Credits\n\n");
        buffer.append("TAPAAL GUI and Translations:\n");
            buffer.append("Mathias Andersen, Sine V. Birch, Jacob Hjort Bundgaard, Joakim Byg, Malo Dautry, \nTanguy Dubois, Jakob Dyhr, Louise Foshammer, Malte Neve-Gr\u00E6sb\u00F8ll, ");
            buffer.append("Lasse Jacobsen, \nMorten Jacobsen,Thomas S. Jacobsen, Jacob J. Jensen, Peter G. Jensen, ");
            buffer.append("Mads Johannsen,\nKenneth Y. J\u00F8rgensen, Mikael H. M\u00F8ller, Christoffer Moesgaard, Kristian Morsing Pedersen,\nThomas Pedersen, Lena S. Ernstsen, Niels N. Samuelsen, Jiri Srba, Mathias G. S\u00F8rensen,\nJakob H. Taankvist, Peter H. Taankvist and Mikkel Tygesen\n");

            buffer.append("Aalborg University 2008-2026\n\n");

        buffer.append("TAPAAL Continuous Engine (verifytapn):\n");
            buffer.append("Alexandre David, Lasse Jacobsen, Morten Jacobsen and Jiri Srba\n");
            buffer.append("Aalborg University 2011-2026\n\n");

        buffer.append("TAPAAL Discrete Engine (verifydtapn):\n");
            buffer.append("Mathias Andersen, Tanguy Dubois, Peter G. Jensen, Heine G. Larsen, Jiri Srba,\n");
            buffer.append("Mathias G. S\u00F8rensen, Jakob H. Taankvist and Mikkel Tygesen\n");
            buffer.append("Aalborg University 2012-2026\n\n");

        buffer.append("TAPAAL Untimed Engine (verifypn):\n");
            buffer.append("Alexander Bilgram, Emil Normann Brandt, Frederik M. B\u00F8nneland, Jakob Dyhr, Malo Dautry, Peter Fogh, \n");
            buffer.append("Jens Emil Fink Højriis, Jonas F. Jensen, Emil Gybel Henriksen, Lasse S. Jensen, Peter G. Jensen,\nNicolaj \u00D8. Jensen, ");
            buffer.append("Tobias S. Jepsen, Mads Johannsen, Kenneth Y. J\u00F8rgensen, Isabella Kaufmann, \n");
            buffer.append("Alan Mozafar Khorsid, Andreas H. Klostergaard, Esben Nielsen, S\u00F8ren M. Nielsen, \nThomas S. Nielsen, ");
            buffer.append("Samuel Pastva, Thomas Pedersen, Kira S. Pedersen, Theodor Risager, Jiri Srba, \nAdam M. St\u00FCck, Andreas S. S\u00F8rensen, Mathias M. S\u00F8rensen, Peter H. Taankvist, Rasmus G. Tollund, \nMikkel Tygesen, Nikolaj J. Ulrik, Simon M. Virenfeldt and Lars K. Oestergaard \n");
            buffer.append("Aalborg University 2014-2026\n\n");


        buffer.append("\n");
        JOptionPane.showMessageDialog(TAPAALGUI.getApp(), buffer.toString(), "About " + TAPAAL.getProgramName(),
                JOptionPane.INFORMATION_MESSAGE, ResourceManager.appIcon());
    }

    @Override
    public void exit() {
        if (showSavePendingChangesDialogForAllTabs(true)) {
            McpServerController.getInstance().stop();
            guiFrameDirectAccess.dispose();
            System.exit(0);
        }
    }

    @Override
    public void openFiles(List<File> files) {
        openTAPNFile(files.toArray(new File[0]));
    }

    @Override
    public void openTAPNFile() {
        final File[] files = FileBrowser.constructor(new String[]{"tapn", "xml", "pnml"}, FileBrowser.userPath).openFiles();
        //show loading cursor
        openTAPNFile(files);
    }

    @Override
    public void importPNMLFile() {
        final File[] files = FileBrowser.constructor("Import PNML", "pnml", FileBrowser.userPath).openFiles();

        openPNMLFile(files);
    }

    private void openTAPNFile(File[] files) {
        guiFrameDirectAccess.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        //Do loading
        SwingWorker<List<PetriNetTab>, Void> worker = new SwingWorker<List<PetriNetTab>, Void>() {
            @Override
            protected List<PetriNetTab> doInBackground() throws Exception {
                List<PetriNetTab> filesOpened = new ArrayList<>();
                for(File f : files){
                    if(f.exists() && f.isFile() && f.canRead()){
                        FileBrowser.userPath = f.getParent();

                        FileType fileType = inferFileType(f);
                        if (fileType == FileType.PNML) {
                            filesOpened.add(PetriNetTab.createNewTabFromPNMLFile(f));
                        } else if (fileType == FileType.TAPN) {
                            filesOpened.add(PetriNetTab.createNewTabFromFile(f));
                        } else {
                            throw new UnsupportedOperationException("The file " + f.getName() + " has an unsupported file extension. Please use a .tapn, .xml or .pnml file.");
                        }
                    }
                }

                return filesOpened;
            }
            @Override
            protected void done() {
                try {
                    List<PetriNetTab> tabs = get();
                    for (PetriNetTab tab : tabs) {
                        if (tab == null) continue;
                        openTab(tab);

                        //Don't auto-layout on empty net or net too big to draw, hotfix for issue #1960000, we assume only pnml file does not have layout, and they always only have one component
                        if (tab.network().paintNet() && !tab.currentTemplate().getHasPositionalInfo() && (tab.currentTemplate().guiModel().getPlaces().length + tab.currentTemplate().guiModel().getTransitions().length) > 0) {
                            int dialogResult = JOptionPane.showConfirmDialog (TAPAALGUI.getApp(), "The net does not have any layout information. Would you like to do automatic layout?","Automatic Layout?", JOptionPane.YES_NO_OPTION);
                            if(dialogResult == JOptionPane.YES_OPTION) {
                                SmartDrawDialog.showSmartDrawDialog();
                            }
                        }
                    }


                } catch (Exception e) {
                    String message = e.getMessage();

                    if (message.contains("Exception:")) {
                        message = message.split(":", 2)[1];
                    }
                    JOptionPane.showMessageDialog(TAPAALGUI.getApp(),
                        message,
                        "Error loading file",
                        JOptionPane.ERROR_MESSAGE);
                    e.printStackTrace();
                    return;
                }finally {
                    guiFrameDirectAccess.setCursor(Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR));
                }
            }
        };
        worker.execute();

        //Sleep redrawing thread (EDT) until worker is done
        //This enables the EDT to schedule the many redraws called in createNewTabFromPNMLFile(f); much better
        while(!worker.isDone()) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                // TODO Auto-generated catch block
                e.printStackTrace();
            }
        }
    }

    private enum FileType {
        TAPN, PNML, UNKNOWN
    }

    private FileType inferFileType(File file) {
        String fileName = file.getName().toLowerCase();
        try {
            String content = Files.readString(file.toPath());
            if (content.contains("<query") || content.contains("<feature") || !content.contains("<page")) {
                return FileType.TAPN;
            } else if (content.contains("<pnml")) {
                return FileType.PNML;
            }
        } catch (IOException ignore) {}

        if (fileName.endsWith(".tapn") || fileName.endsWith(".xml")) {
            return FileType.TAPN;
        } else if (fileName.endsWith(".pnml")) {
            return FileType.PNML;
        } else {
            return FileType.UNKNOWN;
        } 
    }

    private void openPNMLFile(File[] files) {
        //Show loading cursor
        guiFrameDirectAccess.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        //Do loading of net
        SwingWorker<List<PetriNetTab>, Void> worker = new SwingWorker<List<PetriNetTab>, Void>() {
            @Override
            protected List<PetriNetTab> doInBackground() throws Exception {
                List<PetriNetTab> fileOpened = new ArrayList<>();
                for(File f : files){
                    if(f.exists() && f.isFile() && f.canRead()){
                        FileBrowser.userPath = f.getParent();
                        fileOpened.add(PetriNetTab.createNewTabFromPNMLFile(f));
                    }
                }
                return fileOpened;
            }
            @Override
            protected void done() {
                try {
                    List<PetriNetTab> tabs = get();

                    for (PetriNetTab tab : tabs) {
                        openTab(tab);
                        //Don't autolayout on empty net or net too big to draw, hotfix for issue #1960000. Imported PNML will only have one template.
                        if(tab.network().paintNet() && !tab.currentTemplate().getHasPositionalInfo() && (tab.currentTemplate().guiModel().getPlaces().length + tab.currentTemplate().guiModel().getTransitions().length) > 0) {
                            int dialogResult = JOptionPane.showConfirmDialog (TAPAALGUI.getApp(), "The net does not have any layout information. Would you like to do automatic layout?","Automatic Layout?", JOptionPane.YES_NO_OPTION);
                            if(dialogResult == JOptionPane.YES_OPTION) {
                                SmartDrawDialog.showSmartDrawDialog();
                            }
                        }
                    }
                } catch (Exception e) {
                    JOptionPane.showMessageDialog(TAPAALGUI.getApp(),
                        e.getMessage(),
                        "Error loading file",
                        JOptionPane.ERROR_MESSAGE);
                    e.printStackTrace();
                    return;
                }finally {
                    guiFrameDirectAccess.setCursor(Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR));
                }
            }
        };
        worker.execute();

        //Sleep redrawing thread (EDT) until worker is done
        //This enables the EDT to schedule the many redraws called in createNewTabFromPNMLFile(f); much better
        while(!worker.isDone()) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                // TODO Auto-generated catch block
                e.printStackTrace();
            }
        }
    }

    //XXX 2018-05-23 kyrke, moved from CreateGui, static method
    //Needs further refactoring to seperate conserns
    public void checkForUpdate(boolean forcecheck) {
        final VersionChecker versionChecker = new VersionChecker();
        if (versionChecker.checkForNewVersion(forcecheck)) {
            StringBuilder message = new StringBuilder("There is a new version of TAPAAL available at www.tapaal.net.");
            message.append("\n\nCurrent version: ");
            message.append(TAPAAL.VERSION);
            message.append("\nNew version: ");
            message.append(versionChecker.getNewVersionNumber());
            String changelog = versionChecker.getChangelog();
            if (!changelog.equals("")){
                message.append('\n');
                message.append('\n');
                message.append("Changelog:");
                message.append('\n');
                message.append(changelog);
            }
            JOptionPane optionPane = new JOptionPane();
            optionPane.setMessage(message.toString());
            optionPane.setMessageType(JOptionPane.INFORMATION_MESSAGE);
            JButton updateButton, laterButton, ignoreButton;
            updateButton = new JButton("Update now");
            updateButton.setMnemonic(KeyEvent.VK_C);
            optionPane.add(updateButton);
            laterButton = new JButton("Update later");
            laterButton.setMnemonic(KeyEvent.VK_C);
            optionPane.add(laterButton);
            ignoreButton = new JButton("Ignore this update");
            laterButton.setMnemonic(KeyEvent.VK_C);
            optionPane.add(ignoreButton);

            optionPane.setOptions(new Object[] {updateButton, laterButton, ignoreButton});


            final JDialog dialog = optionPane.createDialog(TAPAALGUI.getApp(), "New Version of TAPAAL");
            laterButton.addActionListener(e -> {
                Preferences.getInstance().setLatestVersion(null);
                dialog.setVisible(false);
                dialog.dispose ();
            });
            updateButton.addActionListener(e -> {
                Preferences.getInstance().setLatestVersion(null);
                dialog.setVisible(false);
                dialog.dispose();
                GuiFrameController.showInBrowserDeprecatedDirectCall("http://www.tapaal.net/download");
            });
            ignoreButton.addActionListener(e -> {
                Preferences.getInstance().setLatestVersion(versionChecker.getNewVersionNumber());
                dialog.setVisible(false);
                dialog.dispose ();
            });

            updateButton.requestFocusInWindow();
            dialog.getRootPane().setDefaultButton(updateButton);
            dialog.setVisible(true);
        }
    }

    private static void openBrowser(URI url){
        //open the default browser on this page
        try {
            java.awt.Desktop.getDesktop().browse(url);
        } catch (IOException | UnsupportedOperationException e) {
            Logger.log("Cannot open the browser.");
            e.printStackTrace();
            JOptionPane.showMessageDialog(TAPAALGUI.getApp(), "There was a problem opening the default web browser \n" +
                            "Please open the url in your browser by entering " + url.toString(),
                    "Error opening browser", JOptionPane.ERROR_MESSAGE);
        }
    }

    //XXX should be private, but for now used in action not yet moved to controller
    @Deprecated
    public static void showInBrowserDeprecatedDirectCall(String address) {
        showInBrowser(address);
    }
    private static void showInBrowser(String address) {
        try {
            URI url = new URI(address);
            openBrowser(url);
        } catch (URISyntaxException e) {
            // TODO Auto-generated catch block
            Logger.log("Error converting to URL");
            e.printStackTrace();
        }
    }

    @Override
    public void save() {
        save(currentTab.get());
    }
    @Override
    public void saveAs(){
        saveAs(currentTab.get());
    }

    @Override
    public void showBatchProcessingDialog() {
        if (showSavePendingChangesDialogForAllTabs(false)) {
            BatchProcessingDialog.showBatchProcessingDialog();
        }
    }

    /**
     * What to do with a net the AI agent opened from a file: save into that file, save as another, close it without
     * saving (only offered when it is closed with changes), or nothing.
     */
    enum AgentSaveChoice { SAVE, SAVE_AS, DONT_SAVE, CANCEL }

    /**
     * Asks the user what to do with a net the AI agent opened from the given file: on Save (false) Save, Save As… or
     * Cancel; when it is closed with changes (true) also Don't Save. Tests replace it, so that no dialog opens.
     */
    static java.util.function.BiFunction<File, Boolean, AgentSaveChoice> askAgentSave = GuiFrameController::showAgentSaveDialog;

    /** Save As's file chooser: from the folder (or null) and the suggested name to the chosen path, or null. Tests replace it. */
    static java.util.function.BiFunction<String, String, String> chooseSaveFile =
        (folder, name) -> FileBrowser.constructor("Timed-Arc Petri Net", "tapn", folder).saveFile(name);

    /** The file the AI agent opened {@code tab}'s net from, while the user has not saved it; else null. */
    private static File openedByAgentFrom(TabActions tab) {
        return tab.getFile() != null && tab instanceof PetriNetTab t ? t.openedByAgentFrom() : null;
    }

    /**
     * What Save does with {@code tab}: as usual ({@link AgentSaveChoice#SAVE}), except for a net the AI agent opened from
     * a file and the user has not saved yet, where the user is asked first (the agent may have opened a file the user
     * never did, and its edits would be written into it).
     */
    static AgentSaveChoice saveChoice(TabActions tab) {
        File agentFile = openedByAgentFrom(tab);
        return agentFile == null ? AgentSaveChoice.SAVE : askAgentSave.apply(agentFile, false);
    }

    private static AgentSaveChoice showAgentSaveDialog(File file, boolean closing) {
        Object[] options = closing ? new Object[]{"Save", "Save As\u2026", "Don't Save", "Cancel"} : new Object[]{"Save", "Save As\u2026", "Cancel"};
        String message = closing
            ? "This net was opened by the AI agent from " + file.getPath() + " and has changes.\nSave them into that file?"
            : "This net was opened by the AI agent from " + file.getPath() + ".\nSave the changes into that file?";
        int answer = JOptionPane.showOptionDialog(TAPAALGUI.getApp(), message, "Save a net the AI agent opened",
            JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
        if (answer < 0) return AgentSaveChoice.CANCEL;
        return switch ((String) options[answer]) {
            case "Save" -> AgentSaveChoice.SAVE;
            case "Don't Save" -> AgentSaveChoice.DONT_SAVE;
            case "Cancel" -> AgentSaveChoice.CANCEL;
            default -> AgentSaveChoice.SAVE_AS;
        };
    }

    /** Save: true when the net was saved. */
    static boolean save(TabActions tab) {
        switch (saveChoice(tab)) {
            case SAVE_AS: return saveAs(tab);
            case CANCEL:
            case DONT_SAVE: return false;
            default: return saveWithoutAsking(tab);
        }
    }

    private static boolean saveWithoutAsking(TabActions tab) {
        File modelFile = tab.getFile();
        if (modelFile != null) { // ordinary save
            return tab.saveNet(modelFile);
        }
        return saveAs(tab);
    }

    /** Save As: true when the net was saved. */
    static boolean saveAs(TabActions tab) {
        String suggestedName = tab.getTabTitle();
        String path = null;
        if (tab.getFile() != null) {
            path = tab.getFile().getParent();
            suggestedName = tab.getFile().getName();
        }

        String filename = chooseSaveFile.apply(path, suggestedName);
        return filename != null && tab.saveNet(new File(filename));
    }

    /**
     * If current net has modifications, asks if you want to save and does it if
     * you want.
     *
     * @return true if handled, false if cancelled
     */
    private boolean showSavePendingChangesDialog(TabActions tab) {
        if(null == tab) return false;

        if (tab.getNetChanged() || conversationNotSaved(tab)) {
            //XXX: this cast should not be done, its a quick fix while refactoring //kyrke 2019-12-31
            changeToTab((PetriNetTab) tab);
            return saveBeforeClosing(tab);
        }
        return true;
    }

    /** Whether {@code tab} has an AI agent chat conversation that its Save would store and that is not stored yet. */
    static boolean conversationNotSaved(TabActions tab) {
        return tab instanceof PetriNetTab t && PetriNetTab.agentConversationNotSaved.test(t);
    }

    /**
     * Before {@code tab} closes: asks about its changes ({@link #savePendingChanges}), or, for an unchanged net, about
     * its AI agent conversation that is not saved with it ({@link #saveConversation}), and saves as answered.
     *
     * @return true if it may close, false if cancelled (or the save failed)
     */
    static boolean saveBeforeClosing(TabActions tab) {
        if (tab.getNetChanged()) return savePendingChanges(tab);
        if (conversationNotSaved(tab)) return saveConversation(tab);
        return true;
    }

    /**
     * Asks whether to save the unchanged net of {@code tab} to keep its AI agent conversation (Save, Don't Save, Cancel),
     * and saves it: as Save does, for a net the AI agent opened from a file into that file.
     *
     * @return true if it may close, false if cancelled (or the save failed)
     */
    static boolean saveConversation(TabActions tab) {
        int answer = askConversationSave.apply(tab.getTabTitle());
        if (answer == JOptionPane.YES_OPTION) return openedByAgentFrom(tab) != null ? saveWithoutAsking(tab) : save(tab);
        return answer == JOptionPane.NO_OPTION;
    }

    /** Asks the question of {@link #saveConversation} about the net titled as given: YES (Save), NO (Don't Save) or CANCEL. Tests replace it. */
    static java.util.function.Function<String, Integer> askConversationSave = title -> {
        Object[] options = {"Save", "Don't Save", "Cancel"};
        int answer = JOptionPane.showOptionDialog(TAPAALGUI.getApp(), "The AI agent conversation about " + title
                + " is not saved with the net.\nSave the net to keep the conversation?", "Keep the AI agent conversation",
            JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
        return answer == 0 ? JOptionPane.YES_OPTION : answer == 1 ? JOptionPane.NO_OPTION : JOptionPane.CANCEL_OPTION;
    };

    /** TAPAAL's question about a net's changes before it closes, with the given message: a YES_NO_CANCEL answer. Tests replace it. */
    static java.util.function.Function<String, Integer> askSaveChanges = message -> JOptionPane.showConfirmDialog(TAPAALGUI.getApp(),
        message, "Confirm Save Current File", JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);

    /**
     * Asks whether to save the changes of {@code tab} before it is closed, and does: for a net the AI agent opened from a
     * file in one question that says so (see {@link #askAgentSave}), else in TAPAAL's own.
     *
     * @return true if handled, false if cancelled (or the save failed)
     */
    static boolean savePendingChanges(TabActions tab) {
        File agentFile = openedByAgentFrom(tab);
        if (agentFile != null) {
            switch (askAgentSave.apply(agentFile, true)) {
                case SAVE: return saveWithoutAsking(tab);
                case SAVE_AS: return saveAs(tab);
                case DONT_SAVE: return true;
                default: return false;
            }
        }
        int result = askSaveChanges.apply("The net has been modified. Save the current net?"
            + (conversationNotSaved(tab) ? "\nSaving also keeps its AI agent conversation." : ""));

        switch (result) {
            case JOptionPane.YES_OPTION:
                return save(tab);
            case JOptionPane.NO_OPTION:
                return true;
            default:
                return false;
        }
    }

    /**
     * If current net has modifications, asks if you want to save and does it if
     * you want.
     *
     * @return true if handled, false if cancelled
     */
    private boolean showSavePendingChangesDialogForAllTabs(boolean conversationsToo) {
        return saveBeforeClosingAll(getTabs(), conversationsToo, this::changeToTab);
    }

    /**
     * Asks, tab by tab (each selected first), about the changes and, with {@code conversationsToo} (quitting), the AI
     * agent conversations not saved with their nets, and saves as answered.
     *
     * @return true if all may close, false at the first Cancel (or failed save)
     */
    static boolean saveBeforeClosingAll(List<PetriNetTab> tabs, boolean conversationsToo, java.util.function.Consumer<PetriNetTab> select) {
        for (PetriNetTab tab : tabs) {
            if (tab.getNetChanged() || conversationsToo && conversationNotSaved(tab)) {
                select.accept(tab);
                if (!saveBeforeClosing(tab)) return false;
            }
        }
        return true;
    }

    @Override
    public void toggleQueries(){
        setQueries(!showQueries);
    }

    public void setQueries(boolean b){
        showQueries = b;

        guiFrame.setShowQueriesSelected(showQueries);
        //currentTab.ifPresent(o->o.showQueries(showQueries));
        getTabs().forEach(o->o.showQueries(showQueries));
    }

    @Override
    public void toggleConstants(){
        setConstants(!showConstants);
    }

    public void setConstants(boolean b){
        showConstants = b;

        guiFrame.setShowConstantsSelected(showConstants);
        //currentTab.ifPresent(o->o.showConstantsPanel(showConstants));
        getTabs().forEach(o->o.showConstantsPanel(showConstants));

    }

    @Override
    public void toggleTokenAge(){
        setTokenAge(!showTokenAge);
    }
    public void setTokenAge(boolean b){
        showTokenAge = b;

        Preferences.getInstance().setShowTokenAge(showTokenAge);

        guiFrame.setShowTokenAgeSelected(showTokenAge);
        currentTab.ifPresent(TabActions::repaintAll);

    }

    @Override
    public void toggleColorTokens(){
        setColorTokens(!showColoredTokens);
    }
    public void setColorTokens(boolean b){
        showColoredTokens = b;

        Preferences.getInstance().setShowColoredTokens(showColoredTokens);
        guiFrame.setShowColoredTokensSelected(showColoredTokens);
        currentTab.ifPresent(TabActions::repaintAll);
    }

    @Override
    public void toggleZeroToInfinityIntervals() {
        setZeroToInfinityIntervals(!showZeroToInfinityIntervals);
    }
    public void setZeroToInfinityIntervals(boolean b) {
        showZeroToInfinityIntervals = b;

        guiFrame.setShowZeroToInfinityIntervalsSelected(showZeroToInfinityIntervals);

        Preferences.getInstance().setShowZeroInfIntervals(showZeroToInfinityIntervals);
        currentTab.ifPresent(TabActions::repaintAll);
    }

    @Override
    public void toggleComponents(){
        setComponents(!showComponents);
    }

    public void setComponents(boolean b){
        showComponents = b;

        guiFrame.setShowComponentsSelected(showComponents);
        //currentTab.ifPresent(o->o.showComponents(showComponents));
        getTabs().forEach(o->o.showComponents(showComponents));
    }

    @Override
    public void toggleSharedPT(){
        setSharedPT(!showSharedPT);
    }

    public void setSharedPT(boolean b){
        showSharedPT = b;

        guiFrame.setShowSharedPTSelected(showSharedPT);
        getTabs().forEach(o->o.showSharedPT(showSharedPT));
    }

    @Override
    public void toggleEnabledTransitionsList(){
        setEnabledTransitionsList(!showEnabledTransitions);
    }
    
    @Override
    public void setEnabledTransitionsList(boolean b) {
        showEnabledTransitions = b;
        guiFrame.setShowEnabledTransitionsSelected(b);
        currentTab.ifPresent(o->o.showEnabledTransitionsList(b));
    }

    @Override
    public boolean isEnabledTransitionsListVisible() {
        return showEnabledTransitions;
    }

    @Override
    public void toggleDelayEnabledTransitions(){
        setDelayEnabledTransitions(!showDelayEnabledTransitions);
    }

    private void setDelayEnabledTransitions(boolean b) {
        showDelayEnabledTransitions = b;
        guiFrame.setShowDelayEnabledTransitionsSelected(b);
        currentTab.ifPresent(o->o.showDelayEnabledTransitions(b));
    }

    @Override
    public void toggleDisplayToolTips() {
        showToolTips = !showToolTips;
        setDisplayToolTips(showToolTips);
    }

    private void setDisplayToolTips(boolean b) {
        guiFrame.setShowToolTipsSelected(b);

        Preferences.getInstance().setShowToolTips(b);

        ToolTipManager.sharedInstance().setEnabled(b);
        ToolTipManager.sharedInstance().setInitialDelay(400);
        ToolTipManager.sharedInstance().setReshowDelay(800);
        ToolTipManager.sharedInstance().setDismissDelay(60000);
    }

    @Override
    public void showAdvancedWorkspace() {
        showAdvancedWorkspace(true);
    }

    @Override
    public void showSimpleWorkspace() {
        showAdvancedWorkspace(false);
    }

    private void showAdvancedWorkspace(boolean advanced){
        QueryDialog.setAdvancedView(advanced);
        setComponents(advanced);
        setSharedPT(advanced);
        setConstants(advanced);

        //Queries and enabled transitions should always be shown
        setQueries(true);
        setEnabledTransitionsList(true);
        setDisplayToolTips(true);

        currentTab.ifPresent(TabActions::setResizeingDefault);

        if (advanced) {

            setZeroToInfinityIntervals(true);
            setTokenAge(true);

        } else {
            setZeroToInfinityIntervals(false);
            setTokenAge(false);
        }

        //Delay-enabled Transitions
        //showDelayEnabledTransitions(advanced);
        DelayEnabledTransitionControl.getInstance().setValue(new BigDecimal("0.1"));
        DelayEnabledTransitionControl.getInstance().setDelayMode(ShortestDelayMode.getInstance());
        SimulationControl.getInstance().setRandomTransitionMode(false);
    }

}
