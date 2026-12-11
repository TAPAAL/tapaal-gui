package net.tapaal.mcp.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.Scrollable;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.HyperlinkEvent;

import net.tapaal.Preferences;
import net.tapaal.mcp.acp.AcpSession;
import net.tapaal.mcp.acp.Attachment;
import net.tapaal.mcp.acp.ChatFormat;
import net.tapaal.mcp.acp.ChatModel;
import net.tapaal.mcp.acp.ChatModel.Item;
import net.tapaal.mcp.explain.ViewTool;
import net.tapaal.mcp.server.McpServer;
import net.tapaal.mcp.server.McpServerController;
import net.tapaal.mcp.tools.OnEdt;
import net.tapaal.mcp.tools.reading.GuiWorkspace;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import pipe.gui.TAPAALGUI;
import pipe.gui.petrinet.PetriNetTab;

/**
 * The AI agent chat panel's content: the agent and its state, the transcript, the plan and the input, over a
 * {@link ChatModel} and its {@link AcpSession}. Owned by {@link AgentChat}, which docks it in the {@link AgentSideArea}
 * of TAPAAL's window or shows it in {@link AgentChatWindow}. Call on the EDT.
 */
final class AgentChatPanel extends JPanel {
    private static final String COPY_LABEL = "Copy";
    private final JButton copyButton = new JButton(COPY_LABEL);

    /** Copies {@link ChatModel#asText()} to the clipboard; the button says "Copied" for a moment. */
    private void copyConversation() {
        copy(model.asText());
        copyButton.setText("Copied");
        javax.swing.Timer back = new javax.swing.Timer(1500, e -> copyButton.setText(COPY_LABEL));
        back.setRepeats(false);
        back.start();
    }

    private static void copy(String text) {
        try {
            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new java.awt.datatransfer.StringSelection(text), null);
        } catch (IllegalStateException | java.awt.HeadlessException busy) {
            // The clipboard is in use by another program, or there is none: nothing is copied.
        }
    }

    /** A menu with Copy (the selected text) and Copy conversation, for a message's text. */
    private void addCopyMenu(JEditorPane pane) {
        javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();
        javax.swing.JMenuItem copySelection = new javax.swing.JMenuItem("Copy");
        copySelection.addActionListener(e -> pane.copy());
        javax.swing.JMenuItem copyAll = new javax.swing.JMenuItem("Copy conversation");
        copyAll.addActionListener(e -> copyConversation());
        javax.swing.JMenuItem copyMessage = new javax.swing.JMenuItem("Copy this message");
        menu.add(copySelection);
        menu.add(copyMessage);
        menu.add(copyAll);
        menu.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            @Override
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) {
                copySelection.setEnabled(pane.getSelectionStart() != pane.getSelectionEnd());
            }

            @Override
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {}

            @Override
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) {}
        });
        pane.setComponentPopupMenu(menu);
        pane.putClientProperty(COPY_MESSAGE, copyMessage);
    }

    private static final String COPY_MESSAGE = "tapaal.copyMessage";

    /** The agent's name and state's tooltip: what the links do, how the conversation is kept, how to close. */
    static final String ABOUT = "<html>Element names in blue are links: click one to select and show that element in the net.<br>"
        + "Each net has its own conversation, which TAPAAL shows until you start a new one (Reset chat), close the net or<br>"
        + "quit TAPAAL. Saving a net stores only the conversation's id in it, and the chat reopens the conversation<br>"
        + "when you open the net again.<br>"
        + "Close, Escape or typing exit close this panel; the agent and the conversation stay until you open it again.</html>";

    /** Shown in the empty input. */
    static final String PLACEHOLDER = "Ask the agent… (Enter sends)";

    private static final Color ERROR_COLOR = new Color(0xC6, 0x28, 0x28);
    private static final Color REFUSED_COLOR = new Color(0xB2, 0x5E, 0x00);
    private static final Color READY_COLOR = new Color(0x1B, 0x7A, 0x2E);
    private static final Color WORKING_COLOR = new Color(0x15, 0x65, 0xC0);
    private static final Color ACCENT = new Color(0x15, 0x65, 0xC0);

    private final ChatModel model;
    private final AcpSession session;
    /** The conversation's key in the endpoint's address, so that its tools act on its net; null: the plain address. */
    private final String conversationKey;
    /** What the running agent was started for (agent, command, endpoint); a change restarts it. */
    private String startedFor;
    /** The agent last started, or null. */
    private AgentSetup startedAgent;
    /** The agent started to reopen a saved conversation when it is not the chosen one (its settings, not the chosen agent's, apply); else null. */
    private AgentSetup continuedAgent;

    /**
     * The conversation stored with a net (see {@link TimedArcPetriNetNetwork#agentConversation()}).
     *
     * @param client    the agent it ran with
     * @param sessionId the agent's id of it
     * @param netName   the net's name, as its tab shows it
     */
    record Saved(AgentSetup client, String sessionId, String netName) {
    }

    /** The conversation stored with the selected net, if any; replaced in tests. */
    Function<Object, Saved> savedConversationOf = AgentChatPanel::savedConversation;
    /** The tab whose chat has the conversation with this id open or reopening, or null (then it can be reopened here). */
    Function<String, String> openElsewhere = id -> null;
    /** Whether this conversation has tried to reopen the conversation saved with its net, or has started otherwise. */
    private boolean loadTried;
    /** Where the saved conversation was open when the note said so last, so that the note is not repeated. */
    private String elsewhereNoted;
    private String lastProblem;
    private boolean refreshPending;

    private final JLabel nameLabel = new JLabel();
    private final JLabel stateLabel = new JLabel();
    private final Transcript transcript = new Transcript();
    private final JScrollPane scroll = new JScrollPane(transcript);
    private final List<View> views = new ArrayList<>();
    private final JTextArea planArea = textArea("", null);
    private final JPanel planPanel = new JPanel(new BorderLayout());
    /** While the agent has the turn: "Working for 12s •··" and Stop, above the plan and the input (the steps are in the chat). */
    final JLabel workingLabel = new JLabel();
    /** The working line and Stop after it, shown only while the agent has the turn. */
    final JPanel workingRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final javax.swing.Timer workingTimer = new javax.swing.Timer(400, e -> updateWorking());
    private long workingSince;
    private int workingPhase;
    /** The input, which shows {@link #PLACEHOLDER} in grey while it is empty. */
    private final JTextArea input = new JTextArea(3, 40) {
        @Override
        protected void paintComponent(java.awt.Graphics g) {
            super.paintComponent(g);
            if (!getText().isEmpty()) return;
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            try {
                g2.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setColor(Color.GRAY);
                g2.setFont(getFont());
                java.awt.Insets in = getInsets();
                g2.drawString(PLACEHOLDER, in.left + 2, in.top + g2.getFontMetrics().getAscent());
            } finally {
                g2.dispose();
            }
        }
    };
    /** The files attached to the next message, shown as chips above the input. */
    private final List<Attachment> attachments = new ArrayList<>();
    final JPanel attachmentRow = new JPanel(new WrapLayout(4, 2, null));
    /** What a .tapn file dropped on the chat does: opens the net in TAPAAL, as a drop on TAPAAL's window. Replaced in tests. */
    java.util.function.Consumer<List<java.io.File>> openNets = files -> {
        var controller = TAPAALGUI.getAppGuiController();
        if (controller != null) controller.openFiles(files);
    };
    /** Stop as a small square, so that the working line and it fit a narrow chat; its tooltip and name say Stop. */
    final JButton stopButton = new JButton(new StopIcon());
    private final JButton dockButton = new JButton();
    /** The header (the agent, its state, Stop, Float or Dock, Close) and the row under the input; they wrap when narrow. */
    final JPanel header = new JPanel();
    final JPanel buttonRow = new JPanel();
    /** Stop, Float or Dock, and Close: one group, never split. */
    final JPanel headerButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
    /** What Close (and Escape, Ctrl+D, exit) does: hides the chat. Set by {@link AgentChat}; tests have no host. */
    Runnable onClose = this::hideWindow;
    /** What Float and Dock do: move the chat to its own window, or back into TAPAAL's window. */
    Runnable onToggleDock = () -> {};
    /** The ids the transcript links, per refresh (looked up once each). */
    private Predicate<String> isId = id -> false;
    /** The net (selected tab) the links were made for. */
    private Object linkedNet;
    /** The selected net (tab), and how its ids are looked up; replaced in tests. */
    Supplier<Object> selectedNet = AgentChatPanel::guiSelectedNet;
    Function<Object, Predicate<String>> idsOf = net -> {
        GuiWorkspace ws = new GuiWorkspace();
        return id -> OnEdt.inConversation(conversationKey(), () -> ViewTool.hasId(ws, id)); // in the conversation's net
    };

    AgentChatPanel(ChatModel model, AcpSession session) {
        this(model, session, null);
    }

    /** @param conversationKey the conversation's key in the endpoint's address, or null for the plain address */
    AgentChatPanel(ChatModel model, AcpSession session, String conversationKey) {
        super(new BorderLayout());
        this.model = model;
        this.session = session;
        this.conversationKey = conversationKey;

        // Header: the agent and its state at the left (Stop is after the working line); Float (or Dock) and Close at the right, as one group that
        // goes to a line of its own (at the right) when the header is too narrow.
        Component headerSpring = javax.swing.Box.createRigidArea(new Dimension(0, 0));
        header.setLayout(new WrapLayout(6, 4, headerSpring));
        header.setBorder(BorderFactory.createEmptyBorder(8, 10, 6, 10));
        nameLabel.setFont(nameLabel.getFont().deriveFont(Font.BOLD));
        nameLabel.putClientProperty("html.disable", Boolean.TRUE);
        nameLabel.setToolTipText(ABOUT);
        stateLabel.setToolTipText(ABOUT);
        header.add(nameLabel);
        header.add(stateLabel);
        header.add(headerSpring);
        JButton newButton = new JButton("Reset chat");
        newButton.setToolTipText("Start a new conversation with the same agent; this one is not kept");
        copyButton.setToolTipText("Copy the whole conversation as text, to paste elsewhere (to select part of a message, drag over it and press "
            + (System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("mac") ? "⌘C" : "Ctrl+C") + ")");
        copyButton.addActionListener(e -> copyConversation());
        JButton closeButton = new JButton("Close");
        headerButtons.add(dockButton);
        headerButtons.add(closeButton);
        // Room around the buttons, so Close does not touch the panel's edge.
        headerButtons.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 4));
        header.add(headerButtons);
        for (JButton b : List.of(dockButton, closeButton, copyButton, newButton)) {
            b.putClientProperty("JComponent.sizeVariant", "small"); // smaller on macOS; other looks ignore it
            b.setMargin(new java.awt.Insets(2, 8, 2, 8)); // narrower in the other looks, so the rows fit a narrow chat
        }
        dockButton.addActionListener(e -> onToggleDock.run());
        setDocked(true);

        scroll.setBorder(BorderFactory.createMatteBorder(1, 0, 1, 0, Color.LIGHT_GRAY));
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);

        // The plan, when the agent has one, above the input.
        JLabel planTitle = new JLabel("Plan");
        planTitle.setFont(planTitle.getFont().deriveFont(Font.BOLD));
        planPanel.setBorder(BorderFactory.createEmptyBorder(4, 10, 0, 10));
        planPanel.add(planTitle, BorderLayout.NORTH);
        planPanel.add(planArea, BorderLayout.CENTER);
        planPanel.setVisible(false);

        // Input: Enter sends, Shift+Enter a new line.
        input.setLineWrap(true);
        input.setWrapStyleWord(true);
        input.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "tapaal-send");
        input.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), "insert-break");
        input.getActionMap().put("tapaal-send", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                send();
            }
        });
        JScrollPane inputScroll = new JScrollPane(input);
        // A plain clickable square, not a look-and-feel button: macOS's buttons keep a wide minimum size.
        stopButton.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 4));
        stopButton.setContentAreaFilled(false);
        stopButton.setBorderPainted(false);
        stopButton.setFocusPainted(false);
        stopButton.setOpaque(false);
        stopButton.setRolloverEnabled(true);
        stopButton.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        stopButton.setToolTipText("Stop: end the agent's turn");
        stopButton.getAccessibleContext().setAccessibleName("Stop");

        closeButton.setToolTipText("Close the chat (also Escape, or typing exit); the agent and the conversation stay until you open it again");
        closeButton.addActionListener(e -> closeWindow());
        // Escape, or Ctrl+D in an empty input (a terminal's end of input), close the chat too. Only while the focus is
        // in the chat: docked, it shares TAPAAL's window, where Escape means other things.
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "tapaal-close");
        getActionMap().put("tapaal-close", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                closeWindow();
            }
        });
        swallowPlainKeys();
        input.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_D, InputEvent.CTRL_DOWN_MASK), "tapaal-eof");
        input.getActionMap().put("tapaal-eof", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (input.getText().isBlank()) closeWindow();
            }
        });
        input.setToolTipText("Enter sends; Shift+Enter starts a new line. Drop files on the chat or paste an image to attach them");
        // Under the input: Copy all and New. There is no Send button: Enter sends, as the input's placeholder says.
        buttonRow.setLayout(new WrapLayout(6, 4, null)); // one line, or two in a very narrow chat
        buttonRow.add(copyButton);
        buttonRow.add(newButton);
        JPanel inputPanel = new JPanel(new BorderLayout(0, 6));
        inputPanel.setBorder(BorderFactory.createEmptyBorder(6, 10, 8, 10));
        inputPanel.add(inputScroll, BorderLayout.CENTER);
        attachmentRow.setVisible(false);
        inputPanel.add(attachmentRow, BorderLayout.NORTH);
        inputPanel.add(buttonRow, BorderLayout.SOUTH);
        workingLabel.setFont(workingLabel.getFont().deriveFont(Font.ITALIC));
        workingLabel.setForeground(WORKING_COLOR);
        workingLabel.putClientProperty("html.disable", Boolean.TRUE);
        // As wide as the line will get, so that Stop after it stays put while the seconds grow.
        java.awt.FontMetrics metrics = workingLabel.getFontMetrics(workingLabel.getFont());
        workingLabel.setPreferredSize(new Dimension(metrics.stringWidth(workingText(0, 999)) + 2,
            metrics.getHeight()));
        workingRow.setBorder(BorderFactory.createEmptyBorder(4, 2, 0, 10));
        workingRow.add(workingLabel);
        workingRow.add(stopButton);
        workingRow.setVisible(false);
        JPanel aboveInput = new JPanel(new BorderLayout());
        aboveInput.add(workingRow, BorderLayout.NORTH);
        aboveInput.add(planPanel, BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout());
        south.add(aboveInput, BorderLayout.NORTH);
        south.add(inputPanel, BorderLayout.CENTER);

        JPanel north = new JPanel(new BorderLayout());
        north.add(header, BorderLayout.NORTH);

        add(north, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        add(south, BorderLayout.SOUTH);

        stopButton.addActionListener(e -> session.cancel());
        newButton.addActionListener(e -> newConversation());
        model.addListener(this::scheduleRefresh);
        transcript.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                relinkIfNetChanged();
            }
        });
        // Files dropped anywhere on the chat, and images pasted into the input, are attached to the next message.
        for (JComponent c : List.of(this, input, transcript, (JComponent) scroll.getViewport())) acceptAttachments(c);
        refresh();
    }

    /** The component takes dropped files and pasted images as attachments; its own text dragging and pasting stay. */
    private void acceptAttachments(JComponent c) {
        if (!(c.getTransferHandler() instanceof AttachHandler)) c.setTransferHandler(new AttachHandler(c.getTransferHandler()));
    }

    /** Takes dropped files and pasted or dropped images; everything else goes to the component's own handler. */
    private final class AttachHandler extends javax.swing.TransferHandler {
        private final javax.swing.TransferHandler own;

        AttachHandler(javax.swing.TransferHandler own) {
            this.own = own;
        }

        // During a drag from another program its data cannot be read yet (only once dropped): canImport goes by the
        // flavors offered, importData reads them.
        @Override
        public boolean canImport(TransferSupport support) {
            if (ours(support.getDataFlavors(), support.isDrop())) {
                if (support.isDrop() && (support.getSourceDropActions() & COPY) != 0) support.setDropAction(COPY);
                return true;
            }
            return own != null && own.canImport(support);
        }

        @Override
        public boolean importData(TransferSupport support) {
            if (!ours(support.getDataFlavors(), support.isDrop())) return own != null && own.importData(support);
            List<Object> taken = filesOrImage(support.getTransferable());
            if (taken.isEmpty()) return own != null && own.importData(support);
            attach(taken);
            return true;
        }

        @Override
        public int getSourceActions(JComponent c) {
            return own == null ? NONE : own.getSourceActions(c);
        }

        @Override
        public void exportAsDrag(JComponent comp, java.awt.event.InputEvent e, int action) {
            if (own != null) own.exportAsDrag(comp, e, action);
        }

        @Override
        public void exportToClipboard(JComponent comp, java.awt.datatransfer.Clipboard clip, int action) {
            if (own != null) own.exportToClipboard(comp, clip, action);
        }
    }

    /**
     * Whether a transfer with these flavors is attached: files, or an image. A pasted image that comes with text (as
     * Excel and Word put a table on the clipboard) is pasted as its text.
     */
    static boolean ours(java.awt.datatransfer.DataFlavor[] flavors, boolean drop) {
        boolean files = false, image = false, text = false;
        for (java.awt.datatransfer.DataFlavor f : flavors) {
            if (f.isFlavorJavaFileListType() || "text".equals(f.getPrimaryType()) && "uri-list".equals(f.getSubType())) files = true;
            else if (f.equals(java.awt.datatransfer.DataFlavor.imageFlavor)) image = true;
            else if (f.isFlavorTextType()) text = true;
        }
        return files || image && (drop || !text);
    }

    /** The files (as File) or the image (as Image) the transfer carries; empty for text and anything else. */
    static List<Object> filesOrImage(java.awt.datatransfer.Transferable t) {
        try {
            if (t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor)
                && t.getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor) instanceof List<?> files) {
                return files.stream().filter(java.io.File.class::isInstance).map(f -> (Object) f).toList();
            }
            for (java.awt.datatransfer.DataFlavor f : t.getTransferDataFlavors()) {
                // a file manager's drop on Linux: the files as a text/uri-list
                if ("text".equals(f.getPrimaryType()) && "uri-list".equals(f.getSubType()) && f.getRepresentationClass() == String.class) {
                    List<Object> files = new ArrayList<>();
                    for (String line : ((String) t.getTransferData(f)).split("\r?\n")) {
                        if (line.startsWith("file:")) files.add(new java.io.File(java.net.URI.create(line.strip())));
                    }
                    if (!files.isEmpty()) return files;
                }
            }
            if (t.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.imageFlavor)
                && t.getTransferData(java.awt.datatransfer.DataFlavor.imageFlavor) instanceof java.awt.Image image) {
                return List.of(image);
            }
        } catch (java.awt.datatransfer.UnsupportedFlavorException | java.io.IOException | IllegalArgumentException
                 | IllegalStateException e) {
            return List.of(); // IllegalStateException includes InvalidDnDOperationException: a drag not yet dropped
        }
        return List.of();
    }

    /**
     * Attaches the files and images to the next message. A .tapn file opens in TAPAAL instead, as a drop on TAPAAL's
     * window does; what cannot be attached is said in a note.
     */
    void attach(List<Object> taken) {
        List<java.io.File> nets = new ArrayList<>();
        List<String> refused = new ArrayList<>();
        boolean tooMany = false;
        for (Object o : taken) {
            if (o instanceof java.io.File f && f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".tapn")) {
                nets.add(f);
                continue;
            }
            if (attachments.size() >= Attachment.MAX_PER_MESSAGE) {
                tooMany = true;
                continue; // a net later in the drop still opens
            }
            try {
                Attachment a = o instanceof java.io.File f ? Attachment.of(f) : Attachment.of(bufferedImage((java.awt.Image) o), pastedName());
                if (attachments.stream().anyMatch(b -> b.uri().equals(a.uri()))) continue; // attached already
                if (a.isImage() && !session.acceptsImages()) {
                    refused.add(a.name() + " is an image, which " + model.agentName() + " does not take.");
                } else if (a.isPdf() && !session.acceptsPdfs()) {
                    refused.add(a.name() + " is a PDF, which " + model.agentName() + " does not take.");
                } else {
                    attachments.add(a);
                }
            } catch (Attachment.Refused e) {
                refused.add(e.getMessage());
            }
        }
        if (tooMany) refused.add("At most " + Attachment.MAX_PER_MESSAGE + " files can go with one message.");
        if (!refused.isEmpty()) model.addNote(ChatModel.Note.Level.WARNING, "Not attached: " + String.join(" ", refused), null);
        showAttachments();
        if (!nets.isEmpty()) openNets.accept(nets);
        focusInput();
    }

    /** The files attached to the next message (for tests). */
    List<Attachment> attachments() {
        return List.copyOf(attachments);
    }

    private String pastedName() {
        int n = 1;
        for (Attachment a : attachments) if (a.name().startsWith("pasted-image")) n++;
        return "pasted-image-" + n + ".png";
    }

    private static java.awt.image.BufferedImage bufferedImage(java.awt.Image image) {
        if (image instanceof java.awt.image.BufferedImage b) return b;
        javax.swing.ImageIcon loaded = new javax.swing.ImageIcon(image); // waits until the image is loaded
        java.awt.image.BufferedImage b = new java.awt.image.BufferedImage(Math.max(1, loaded.getIconWidth()),
            Math.max(1, loaded.getIconHeight()), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = b.createGraphics();
        g.drawImage(loaded.getImage(), 0, 0, null);
        g.dispose();
        return b;
    }

    /** The chips of the attached files: the name and size, and × to remove it. */
    private void showAttachments() {
        attachmentRow.removeAll();
        for (Attachment a : attachments) {
            JPanel chip = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
            chip.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Color.LIGHT_GRAY, 1, true),
                BorderFactory.createEmptyBorder(1, 4, 1, 2)));
            JLabel label = new JLabel(a.name() + " (" + a.sizeText() + ")");
            label.putClientProperty("html.disable", Boolean.TRUE);
            label.setToolTipText((a.isImage() ? "An image" : a.isPdf() ? "A PDF" : "A text file") + " sent with your next message");
            JButton remove = new JButton("×");
            remove.setBorder(BorderFactory.createEmptyBorder(0, 3, 0, 3));
            remove.setContentAreaFilled(false);
            remove.setFocusPainted(false);
            remove.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            remove.setToolTipText("Don't send " + a.name());
            remove.getAccessibleContext().setAccessibleName("Remove " + a.name());
            remove.addActionListener(e -> {
                attachments.remove(a);
                showAttachments();
            });
            chip.add(label);
            chip.add(remove);
            attachmentRow.add(chip);
        }
        attachmentRow.setVisible(!attachments.isEmpty());
        attachmentRow.revalidate();
        attachmentRow.repaint();
    }

    private String conversationKey() {
        return conversationKey;
    }

    /** Focuses the input. */
    void focusInput() {
        input.requestFocusInWindow();
    }

    /**
     * The settings changed: a running agent started with another agent, command, port, token or refusal setting ends
     * (and starts again when {@code restart}), as the refusal decides its folder and the settings it loads at its start.
     */
    void settingsChanged(boolean restart) {
        // A conversation continued with another agent than the chosen one ends only when that agent's settings change.
        String now = settingsKey(continuedAgent != null ? continuedAgent : AgentSetup.chosen());
        if (session.isAlive() && !now.equals(startedFor)) {
            session.close();
            model.addNote(ChatModel.Note.Level.INFO, "The agent's settings changed, so it was stopped.", null);
            if (restart) startIfNeeded(false);
        } else {
            session.setRefuseChanges(Preferences.getInstance().getAgentRefusesChanges());
        }
    }

    /** The settings the chosen agent runs with, compared to tell when it must start again. Never shown. */
    private String settingsKey() {
        return settingsKey(AgentSetup.chosen());
    }

    /** The settings {@code agent} runs with. */
    private String settingsKey(AgentSetup agent) {
        McpServerController controller = McpServerController.getInstance();
        // The refusal too: it decides the agent's folder and which of its settings it loads, fixed at its start.
        return agent.name() + "\n" + agent.acpCommand() + "\n" + controller.url() + "\n" + Preferences.getInstance().getAgentToken()
            + "\n" + Preferences.getInstance().getAgentRefusesChanges();
    }

    /**
     * Starts the agent unless it runs. Without {@code evenAfterError} an agent that failed is not started again (the
     * user sends a message or starts a new conversation for that).
     */
    void startIfNeeded(boolean evenAfterError) {
        if (session.isAlive()) return;
        // An agent that failed starts again only when asked to, or when its settings changed since.
        if (!evenAfterError && model.state() == ChatModel.State.ERROR && settingsKey().equals(startedFor)) return;
        if (loadSavedOnce()) return;
        start(AgentSetup.chosen(), null);
    }

    /**
     * The chat is shown with this conversation for the first time, or about to start it: when it has never started and
     * its net was saved with a conversation, reopens that one (session/load) with the agent it ran with, once. Not when
     * that conversation is open in another tab's chat (the same file opened twice): two agents never share one, so a
     * note says so and this tab starts a new one. Whether it started reopening.
     */
    boolean loadSavedOnce() {
        if (loadTried || session.isAlive()) return false;
        Saved saved = savedConversationOf.apply(selectedNet.get());
        if (saved == null) return false;
        String elsewhere = openElsewhere.apply(saved.sessionId());
        if (elsewhere != null) {
            // not marked as tried: once the other tab has closed or reset, a later show reopens it here
            if (!elsewhere.equals(elsewhereNoted)) {
                model.addNote(ChatModel.Note.Level.INFO, "This net's saved conversation is open in " + elsewhere
                    + "; this tab starts a new conversation.", null);
                elsewhereNoted = elsewhere;
            }
            return false;
        }
        if (!McpServerController.getInstance().isRunning()) return false; // no agent can start: its start says why
        String problem = startProblem(saved.client());
        loadTried = true;
        if (problem != null) {
            model.addNote(ChatModel.Note.Level.INFO, "The conversation saved with " + saved.netName() + " was with " + saved.client()
                + ", which cannot start here, so it is not reopened; a new conversation starts with " + AgentSetup.chosen() + ".",
                problem);
            return false;
        }
        start(saved.client(), new AcpSession.Load(saved.sessionId(), saved.netName()));
        if (saved.client() != AgentSetup.chosen()) {
            model.addNote(ChatModel.Note.Level.INFO, "Conversation saved with " + saved.netName() + " (" + saved.client() + ").", null);
        }
        return true;
    }

    /** Why {@code agent} cannot start in the chat, or null. */
    private static String startProblem(AgentSetup agent) {
        if (!agent.runsInChat()) {
            return agent + " cannot run in TAPAAL's chat panel. Choose another agent in Tools > Connect an AI agent, "
                + "or set Run the agent to In a terminal there.";
        }
        if (agent.acpCommand().isBlank()) {
            return "Type the ACP command that starts your agent in Tools > Connect an AI agent (Run the agent: In "
                + "TAPAAL's chat panel).";
        }
        if (!McpServerController.getInstance().isRunning()) {
            return "The agent endpoint is off. Turn on \"Let AI agents connect\" in Tools > Connect an AI agent.";
        }
        return null;
    }

    /** Starts {@code agent}, reopening the conversation {@code load} unless it is null, or says why it cannot start. */
    private void start(AgentSetup agent, AcpSession.Load load) {
        String problem = startProblem(agent);
        if (problem != null) {
            if (!problem.equals(lastProblem)) model.addNote(ChatModel.Note.Level.ERROR, problem, null);
            lastProblem = problem;
            model.setAgentName(agent.toString());
            model.setState(ChatModel.State.STOPPED);
            return;
        }
        lastProblem = null;
        loadTried = true; // a conversation that has started never reopens a saved one
        Preferences prefs = Preferences.getInstance();
        startedFor = settingsKey(agent);
        startedAgent = agent;
        continuedAgent = load != null && agent != AgentSetup.chosen() ? agent : null;
        ConversationTabs.restarted(conversationKey, load != null); // a new agent session: its getContext starts afresh
        String url = McpServerController.getInstance().url();
        if (url != null && conversationKey != null) url = url.replaceFirst("/mcp$", "") + McpServer.CONVERSATION_PATH + conversationKey;
        session.start(new AcpSession.Launch(AgentLauncher.shellCommand(agent.acpCommand()), AgentTerminal.folder(),
            agent.toString(), url, prefs.getAgentToken(), prefs.getAgentRefusesChanges(),
            McpServerController.getInstance().toolNames()), load);
    }

    /** The open conversation, to be stored with a net the user saves; null when none is open or the agent cannot reopen it. */
    TimedArcPetriNetNetwork.AgentConversation openConversation() {
        String id = session.sessionId();
        if (id == null || startedAgent == null || !session.canLoadSession()
            || !TimedArcPetriNetNetwork.AgentConversation.valid(startedAgent.name(), id)) return null;
        return new TimedArcPetriNetNetwork.AgentConversation(startedAgent.name(), id);
    }

    /** The conversation stored with {@code net} (a tab), if it names a known agent that runs in the chat. */
    private static Saved savedConversation(Object net) {
        if (!(net instanceof PetriNetTab tab) || tab.network().agentConversation() == null) return null;
        TimedArcPetriNetNetwork.AgentConversation c = tab.network().agentConversation();
        try {
            AgentSetup client = AgentSetup.valueOf(c.client());
            return client.runsInChat() ? new Saved(client, c.sessionId(), tab.getTabTitle()) : null;
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    private void send() {
        String text = input.getText().strip();
        if (isExit(text)) {
            // As in a terminal: exit, quit, /exit or /quit end the chat; here they close the chat like Close.
            input.setText("");
            closeWindow();
            return;
        }
        if (text.isEmpty() && attachments.isEmpty() || session.isTurnRunning()) return;
        if (!session.isAlive()) startIfNeeded(true);
        if (session.prompt(text, List.copyOf(attachments))) {
            input.setText("");
            attachments.clear();
            showAttachments();
            for (ChatModel.Question q : model.openQuestions()) model.closed(q, NOT_ANSWERED);
        }
    }

    /**
     * Starts this conversation on a task handed over by another tab's conversation (which opened this net): sent as the
     * first message, as if the user had typed it. Whether it was sent or queued until the agent is ready.
     */
    boolean handOver(String text) {
        startIfNeeded(true);
        return session.prompt(text);
    }

    /**
     * The stop symbol: a ring with a filled square inside, as tall as the text, in the label colour, red under the
     * mouse. Drawn, so that it looks the same in every look and takes little room.
     */
    static final class StopIcon implements javax.swing.Icon {
        static final int SIZE = 16;

        @Override
        public void paintIcon(Component c, java.awt.Graphics g, int x, int y) {
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            try {
                g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                boolean hover = c instanceof javax.swing.AbstractButton b && b.getModel().isRollover();
                Color color = hover ? ERROR_COLOR : UIManager.getColor("Label.foreground");
                g2.setColor(color == null ? Color.DARK_GRAY : color);
                g2.setStroke(new java.awt.BasicStroke(1.6f));
                g2.draw(new java.awt.geom.Ellipse2D.Double(x + 0.8, y + 0.8, SIZE - 1.6, SIZE - 1.6));
                double side = SIZE * 0.42;
                double at = (SIZE - side) / 2;
                g2.fill(new java.awt.geom.Rectangle2D.Double(x + at, y + at, side, side));
            } finally {
                g2.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            return SIZE;
        }

        @Override
        public int getIconHeight() {
            return SIZE;
        }
    }

    /** Whether the user typed one of the terminal's ways to leave: exit, quit, /exit or /quit (any case). */
    static boolean isExit(String text) {
        return text.strip().toLowerCase(java.util.Locale.ROOT).matches("/?(exit|quit)");
    }

    private static final String SWALLOW = "tapaal-swallow";

    /** The keys that TAPAAL's menus may use without Ctrl, Alt or the menu key: letters, digits, space, Delete, punctuation. */
    private static List<Integer> plainKeys() {
        List<Integer> keys = new ArrayList<>();
        for (int k = KeyEvent.VK_A; k <= KeyEvent.VK_Z; k++) keys.add(k);
        for (int k = KeyEvent.VK_0; k <= KeyEvent.VK_9; k++) keys.add(k);
        for (int k = KeyEvent.VK_NUMPAD0; k <= KeyEvent.VK_NUMPAD9; k++) keys.add(k);
        keys.addAll(List.of(KeyEvent.VK_SPACE, KeyEvent.VK_DELETE, KeyEvent.VK_BACK_SPACE, KeyEvent.VK_MINUS, KeyEvent.VK_EQUALS,
            KeyEvent.VK_PLUS, KeyEvent.VK_COMMA, KeyEvent.VK_PERIOD, KeyEvent.VK_SLASH, KeyEvent.VK_SEMICOLON, KeyEvent.VK_QUOTE,
            KeyEvent.VK_OPEN_BRACKET, KeyEvent.VK_CLOSE_BRACKET, KeyEvent.VK_BACK_SLASH, KeyEvent.VK_BACK_QUOTE,
            KeyEvent.VK_MULTIPLY, KeyEvent.VK_ADD, KeyEvent.VK_SUBTRACT, KeyEvent.VK_DIVIDE, KeyEvent.VK_DECIMAL,
            KeyEvent.VK_NUMBER_SIGN, KeyEvent.VK_LESS, KeyEvent.VK_GREATER, KeyEvent.VK_ASTERISK, KeyEvent.VK_QUOTEDBL,
            KeyEvent.VK_COLON, KeyEvent.VK_UNDERSCORE, KeyEvent.VK_EXCLAMATION_MARK, KeyEvent.VK_DOLLAR, KeyEvent.VK_AMPERSAND,
            KeyEvent.VK_AT, KeyEvent.VK_CIRCUMFLEX, KeyEvent.VK_LEFT_PARENTHESIS, KeyEvent.VK_RIGHT_PARENTHESIS,
            KeyEvent.VK_BRACELEFT, KeyEvent.VK_BRACERIGHT));
        return keys;
    }

    /**
     * Docked, the chat shares TAPAAL's window, whose menus have shortcuts without Ctrl (G cycles the grid, Delete deletes
     * the selection, ...); a key typed in the chat must not reach them. The chat takes the presses of those keys, alone
     * or with Shift, after its focused component had them: the input and the messages still edit and move as usual,
     * the typed characters still arrive, and Escape still closes the chat.
     */
    private void swallowPlainKeys() {
        javax.swing.InputMap map = getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        for (int key : plainKeys()) {
            map.put(KeyStroke.getKeyStroke(key, 0), SWALLOW);
            map.put(KeyStroke.getKeyStroke(key, InputEvent.SHIFT_DOWN_MASK), SWALLOW);
        }
        getActionMap().put(SWALLOW, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                // the key press stops here
            }
        });
    }

    /** Also takes the window's other menu shortcuts without Ctrl, Alt or the menu key (such as function keys). */
    @Override
    public void addNotify() {
        super.addNotify();
        javax.swing.JRootPane root = getRootPane();
        javax.swing.JMenuBar bar = root == null ? null : root.getJMenuBar();
        if (bar == null) return;
        javax.swing.InputMap map = getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        int allowed = InputEvent.SHIFT_DOWN_MASK;
        List<javax.swing.MenuElement> todo = new ArrayList<>(List.of(bar.getSubElements()));
        while (!todo.isEmpty()) {
            javax.swing.MenuElement e = todo.remove(todo.size() - 1);
            todo.addAll(List.of(e.getSubElements()));
            if (!(e instanceof javax.swing.JMenuItem item) || item.getAccelerator() == null) continue;
            KeyStroke k = item.getAccelerator();
            if (k.getKeyEventType() != KeyEvent.KEY_PRESSED || (k.getModifiers() & ~allowed & ~InputEvent.SHIFT_MASK) != 0) continue;
            if (k.getKeyCode() == KeyEvent.VK_ESCAPE || map.get(k) != null) continue;
            map.put(k, SWALLOW);
        }
    }

    /** Hides the chat; the agent and the conversation stay for the next Open AI agent. */
    private void closeWindow() {
        onClose.run();
    }

    private void hideWindow() {
        java.awt.Window window = SwingUtilities.getWindowAncestor(this);
        if (window != null) window.setVisible(false);
    }

    /** Labels the dock button: Float while the chat is docked, Dock while it floats. */
    void setDocked(boolean docked) {
        dockButton.setText(docked ? "Float" : "Dock");
        dockButton.setToolTipText(docked ? "Show the chat in its own window, which you can move anywhere"
            : "Show the chat in TAPAAL's window, right of the nets, next to the agent's highlights");
    }

    String dockButtonText() {
        return dockButton.getText();
    }

    /** Reset chat. */
    void newConversation() {
        lastProblem = null;
        loadTried = true; // a new conversation: the saved one is never reopened in this tab
        ConversationTabs.restarted(conversationKey, false); // its getContext starts afresh
        if (session.isAlive() && settingsKey().equals(startedFor)) {
            session.newConversation();
        } else {
            session.close();
            model.clear();
            startIfNeeded(true);
        }
        focusInput();
    }

    /** Redraws the working line: the dots move and the seconds count. */
    private void updateWorking() {
        if (!session.isTurnRunning()) {
            workingTimer.stop();
            workingRow.setVisible(false);
            return;
        }
        workingPhase = (workingPhase + 1) % WORKING_FRAMES.length;
        workingLabel.setText(workingText(workingPhase, (System.currentTimeMillis() - workingSince) / 1000));
    }

    /** The animation at the end of the working line: a big dot moving through three dots, always the same width. */
    private static final String[] WORKING_FRAMES = {"\u2022\u00b7\u00b7", "\u00b7\u2022\u00b7", "\u00b7\u00b7\u2022"};

    /** "Working for 12s" and the animation frame {@code phase}, whose width never changes. */
    static String workingText(int phase, long seconds) {
        return "Working for " + seconds + "s " + WORKING_FRAMES[Math.floorMod(phase, WORKING_FRAMES.length)];
    }

    private void scheduleRefresh() {
        if (refreshPending) return;
        refreshPending = true;
        SwingUtilities.invokeLater(() -> {
            refreshPending = false;
            refresh();
        });
    }

    void refresh() {
        String name = model.agentName();
        nameLabel.setText(name.isEmpty() ? AgentSetup.chosen().toString() : name);
        ChatModel.State state = model.state();
        stateLabel.setText(state.toString());
        stateLabel.setForeground(switch (state) {
            case READY -> READY_COLOR;
            case WORKING -> WORKING_COLOR;
            case ERROR -> ERROR_COLOR;
            default -> UIManager.getColor("Label.foreground");
        });
        boolean running = session.isTurnRunning();
        stopButton.setEnabled(running);
        if (running && !workingTimer.isRunning()) {
            workingSince = System.currentTimeMillis();
            workingPhase = 0;
            workingTimer.start();
        } else if (!running && workingTimer.isRunning()) {
            workingTimer.stop();
        }
        workingRow.setVisible(running);
        if (running) updateWorking();

        List<ChatModel.PlanEntry> plan = model.plan();
        planPanel.setVisible(!plan.isEmpty());
        StringBuilder planText = new StringBuilder();
        for (ChatModel.PlanEntry e : plan) {
            if (planText.length() > 0) planText.append('\n');
            planText.append(switch (e.status()) {
                case "completed" -> "✓ ";
                case "in_progress" -> "◐ ";
                default -> "○ ";
            }).append(model.text(e));
        }
        planArea.setText(planText.toString());

        // Links follow the selected net: messages drawn for another one are drawn again first.
        if (selectedNet.get() != linkedNet) {
            relinkIfNetChanged();
        } else {
            freshLookups();
        }
        List<Item> items = model.items();
        // Drawn again when an item was removed or put before others (an answer sent before a message typed meanwhile).
        boolean same = items.size() >= views.size();
        for (int i = 0; same && i < views.size(); i++) same = views.get(i).item == items.get(i);
        if (!same) {
            transcript.removeAll();
            views.clear();
        }
        JScrollBar bar = scroll.getVerticalScrollBar();
        boolean atBottom = bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum() - 24;
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            if (i < views.size()) {
                View v = views.get(i);
                if (v.version != item.version()) v.show();
            } else {
                View v = viewOf(item);
                v.show();
                views.add(v);
                transcript.add(v.row);
            }
        }
        // the messages' text areas take dropped files too (they would refuse them: they are not editable)
        for (View v : views) acceptAttachmentsIn(v.row);
        transcript.revalidate();
        transcript.repaint();
        // Follow the conversation, unless the user scrolled up to read.
        if (atBottom) SwingUtilities.invokeLater(() -> bar.setValue(bar.getMaximum()));
    }

    private void acceptAttachmentsIn(Component c) {
        // not an editable field (a question's Other:), where a paste is the user's typing
        if (c instanceof javax.swing.text.JTextComponent t && !t.isEditable()) acceptAttachments(t);
        if (c instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) acceptAttachmentsIn(child);
        }
    }

    /** Looks ids up in the selected net from now on (once each), and remembers which net that is. */
    private void linkNet() {
        linkedNet = selectedNet.get();
        freshLookups();
    }

    /** Forgets which ids were looked up (elements may have been added or deleted since). */
    private void freshLookups() {
        Map<String, Boolean> known = new HashMap<>();
        Predicate<String> lookup = idsOf.apply(linkedNet);
        isId = id -> known.computeIfAbsent(id, lookup::test);
    }

    /** The selected tab, or null when none is open. */
    private static Object guiSelectedNet() {
        try {
            return new GuiWorkspace().selectedTab();
        } catch (net.tapaal.mcp.tools.ToolException | RuntimeException none) {
            return null;
        }
    }

    /**
     * Draws the messages again when another net is selected than the one their links were made for, so an id links
     * only to an element of the net shown now. Called when the window is activated and when the pointer enters the
     * transcript, before a link can be clicked.
     */
    void relinkIfNetChanged() {
        if (selectedNet.get() == linkedNet) return;
        linkNet();
        for (View v : views) {
            if (v instanceof MessageView) v.show();
        }
        transcript.revalidate();
        transcript.repaint();
    }

    /** {@code text} as a tooltip that shows it as it is: an agent's text never becomes HTML in it. */
    static String plainTip(String text) {
        if (text == null) return null;
        return "<html>" + ChatFormat.escape(text).replace("\n", "<br>") + "</html>";
    }

    // The transcript's entries.

    /** The transcript's panel: as wide as the window, as tall as its entries. */
    private static final class Transcript extends JPanel implements Scrollable {
        Transcript() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(16, visible.height - 32);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    /** One entry's row: never taller than it needs. */
    private static final class Row extends JPanel {
        Row() {
            super(new BorderLayout(0, 2));
            setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
            setAlignmentX(LEFT_ALIGNMENT);
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    /** The view of one item; {@link #show} draws it again from the model. */
    private abstract class View {
        final Item item;
        final Row row = new Row();
        int version = -1;

        View(Item item) {
            this.item = item;
        }

        void show() {
            version = item.version();
            draw();
            row.revalidate();
        }

        abstract void draw();
    }

    private View viewOf(Item item) {
        if (item instanceof ChatModel.UserMessage) return new MessageView(item, true);
        if (item instanceof ChatModel.AgentMessage) return new MessageView(item, false);
        if (item instanceof ChatModel.Thought) return new ExpandableView(item, "Thinking", true);
        if (item instanceof ChatModel.ToolCall) return new ExpandableView(item, null, false);
        if (item instanceof ChatModel.Note) return new NoteView(item);
        if (item instanceof ChatModel.Permission p) return new PermissionView(p);
        if (item instanceof ChatModel.AuthRequest a) return new AuthView(a);
        if (item instanceof ChatModel.Question q) return new QuestionView(q);
        return new NoteView(item);
    }

    /** A message: the user's (marked at the left) or the agent's, formatted, with ids as links. */
    private final class MessageView extends View {
        private final JEditorPane pane = new JEditorPane();

        MessageView(Item item, boolean user) {
            super(item);
            pane.setContentType("text/html");
            pane.setEditable(false);
            pane.setOpaque(false);
            pane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
            pane.setFont(UIManager.getFont("Label.font"));
            pane.addHyperlinkListener(e -> {
                if (e.getEventType() == HyperlinkEvent.EventType.ACTIVATED && e.getDescription() != null
                    && e.getDescription().startsWith(ChatFormat.LINK_PREFIX)) {
                    // Made for another net: draw the links for the selected one instead of showing a wrong element.
                    if (selectedNet.get() != linkedNet) {
                        relinkIfNetChanged();
                        return;
                    }
                    ViewTool.showId(new GuiWorkspace(), e.getDescription().substring(ChatFormat.LINK_PREFIX.length()));
                }
            });
            pane.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    relinkIfNetChanged();
                }
            });
            if (user) {
                row.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createEmptyBorder(6, 0, 4, 0),
                    BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 3, 0, 0, ACCENT),
                        BorderFactory.createEmptyBorder(0, 8, 0, 0))));
                JLabel who = new JLabel("You");
                who.setFont(who.getFont().deriveFont(Font.BOLD));
                row.add(who, BorderLayout.NORTH);
            }
            row.add(pane, BorderLayout.CENTER);
            addCopyMenu(pane);
            ((javax.swing.JMenuItem) pane.getClientProperty(COPY_MESSAGE)).addActionListener(e -> copy(model.text(item).strip()));
        }

        @Override
        void draw() {
            pane.setText("<html><body>" + ChatFormat.toHtml(model.text(item), isId) + "</body></html>");
        }
    }

    /** A thought or a tool call: one line, which shows the rest when clicked. */
    private final class ExpandableView extends View {
        private final JLabel line = new JLabel();
        private final JTextArea detail;
        private final String prefix;
        private final boolean thought;
        private boolean open;

        ExpandableView(Item item, String prefix, boolean thought) {
            super(item);
            this.prefix = prefix;
            this.thought = thought;
            line.putClientProperty("html.disable", Boolean.TRUE);
            line.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            Color grey = UIManager.getColor("Label.disabledForeground");
            if (thought && grey != null) line.setForeground(grey);
            detail = textArea("", thought ? grey : null);
            if (!thought) detail.setFont(new Font(Font.MONOSPACED, Font.PLAIN, line.getFont().getSize() - 1));
            detail.setBorder(BorderFactory.createEmptyBorder(2, 18, 2, 0));
            detail.setVisible(false);
            line.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    open = !open;
                    show();
                    transcript.revalidate();
                }
            });
            row.add(line, BorderLayout.NORTH);
            row.add(detail, BorderLayout.CENTER);
        }

        @Override
        void draw() {
            String full = thought ? model.text(item) : model.detail(item);
            boolean more = !full.isBlank();
            String arrow = more ? (open ? "▾ " : "▸ ") : "   ";
            if (thought) {
                String first = full.strip().lines().findFirst().orElse("");
                if (first.length() > 90) first = first.substring(0, 90) + "…";
                line.setText(arrow + prefix + (open ? "" : ": " + first));
            } else {
                ChatModel.ToolCall call = (ChatModel.ToolCall) item;
                String mark = switch (call.status()) {
                    case "completed" -> "✓";
                    case "failed" -> "✗";
                    case "in_progress" -> "◐";
                    case ChatModel.STOPPED -> "–";
                    default -> "○";
                };
                line.setText(arrow + mark + " " + model.text(item));
                line.setForeground("failed".equals(call.status()) ? ERROR_COLOR : UIManager.getColor("Label.foreground"));
                line.setToolTipText(statusText(call.status()));
            }
            detail.setText(full);
            detail.setVisible(open && more);
        }
    }

    private static String statusText(String status) {
        return switch (status) {
            case "completed" -> "Done";
            case "failed" -> "Failed";
            case "in_progress" -> "Running";
            case ChatModel.STOPPED -> "Not finished";
            default -> "Waiting";
        };
    }

    /** TAPAAL's note: an error (with the agent's last output to show), a refusal or information. */
    private final class NoteView extends View {
        private final JTextArea text;
        private final JTextArea detail;
        private final JButton toggle = new JButton("Show the agent's last output");

        NoteView(Item item) {
            super(item);
            Color color = UIManager.getColor("Label.foreground");
            if (item instanceof ChatModel.Note n) {
                color = switch (n.level()) {
                    case ERROR -> ERROR_COLOR;
                    case REFUSED, WARNING -> REFUSED_COLOR;
                    default -> UIManager.getColor("Label.disabledForeground") == null ? Color.GRAY
                        : UIManager.getColor("Label.disabledForeground").darker();
                };
            }
            text = textArea("", color);
            detail = textArea("", null);
            detail.setFont(new Font(Font.MONOSPACED, Font.PLAIN, text.getFont().getSize() - 1));
            detail.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Color.GRAY),
                BorderFactory.createEmptyBorder(4, 6, 4, 6)));
            detail.setVisible(false);
            toggle.addActionListener(e -> {
                detail.setVisible(!detail.isVisible());
                toggle.setText(detail.isVisible() ? "Hide the agent's last output" : "Show the agent's last output");
                row.revalidate();
                transcript.revalidate();
            });
            JPanel south = new JPanel(new BorderLayout(0, 4));
            south.setOpaque(false);
            JPanel button = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            button.add(toggle);
            south.add(button, BorderLayout.NORTH);
            south.add(detail, BorderLayout.CENTER);
            row.add(text, BorderLayout.NORTH);
            row.add(south, BorderLayout.CENTER);
        }

        @Override
        void draw() {
            text.setText(model.text(item));
            String more = model.detail(item);
            detail.setText(more);
            toggle.setVisible(!more.isBlank());
        }
    }

    /** The agent asks to run a tool call: its options as buttons, then the answer. */
    private final class PermissionView extends View {
        private final ChatModel.Permission permission;
        private final JTextArea text = textArea("", null);
        private final JPanel buttons = new JPanel(new WrapLayout(6, 4, null));

        PermissionView(ChatModel.Permission permission) {
            super(permission);
            this.permission = permission;
            JPanel card = new JPanel(new BorderLayout(0, 6));
            card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ACCENT),
                BorderFactory.createEmptyBorder(6, 8, 6, 8)));
            card.add(text, BorderLayout.NORTH);
            card.add(buttons, BorderLayout.CENTER);
            row.add(card, BorderLayout.CENTER);
        }

        @Override
        void draw() {
            text.setText("The agent asks to run: " + model.text(permission));
            buttons.removeAll();
            if (permission.answer() != null) {
                JLabel answer = new JLabel("Answered: " + model.redact(permission.answer()));
                answer.putClientProperty("html.disable", Boolean.TRUE);
                buttons.add(answer);
            } else {
                for (ChatModel.Option option : permission.options()) {
                    JButton b = new JButton(model.redact(option.name()));
                    b.putClientProperty("html.disable", Boolean.TRUE);
                    b.addActionListener(e -> session.answer(permission, option));
                    buttons.add(b);
                }
                if (permission.options().isEmpty()) {
                    // The agent offered nothing to choose: let the user answer it cancelled.
                    JButton dismiss = new JButton("Dismiss");
                    dismiss.setToolTipText("Answer the request as cancelled");
                    dismiss.addActionListener(e -> session.dismiss(permission));
                    buttons.add(dismiss);
                }
            }
            buttons.revalidate();
        }
    }

    /** Gives the answer to a question: through the session, starting the agent if it has ended; replaced in tests. */
    java.util.function.BiConsumer<ChatModel.Question, String> answerQuestion = this::answerThroughSession;

    private void answerThroughSession(ChatModel.Question question, String answer) {
        if (!session.isAlive()) startIfNeeded(true);
        session.answer(question, answer);
    }

    /**
     * The answer for several picked choices: each label in double quotes (JSON strings), comma-separated, so a label with
     * a comma in it stays one label: "Red", "Blue, light".
     */
    static String multiAnswer(List<String> labels) {
        return String.join(", ", labels.stream().map(net.tapaal.mcp.json.Json::write).toList());
    }

    /** What a question's card says when the user wrote a message instead of answering it. */
    static final String NOT_ANSWERED = "Not answered: you wrote a message instead.";

    /**
     * The agent asks a question (askUser): one button per choice, or with multiSelect a check box per choice and Send;
     * with other, a field for an answer of the user's own. Once answered, the answer instead.
     */
    private final class QuestionView extends View {
        private final ChatModel.Question question;
        private final JTextArea text = textArea("", null);
        private final JPanel content = new JPanel();

        QuestionView(ChatModel.Question question) {
            super(question);
            this.question = question;
            content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
            content.setOpaque(false);
            JPanel card = new JPanel(new BorderLayout(0, 6));
            card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ACCENT),
                BorderFactory.createEmptyBorder(6, 8, 6, 8)));
            card.add(text, BorderLayout.NORTH);
            card.add(content, BorderLayout.CENTER);
            row.add(card, BorderLayout.CENTER);
        }

        @Override
        void draw() {
            text.setText(model.text(question));
            content.removeAll();
            if (!question.open()) {
                // Once sent, the answer shows as the user's message after the agent's words; until then, here.
                if (question.answer() != null && !question.sent()) {
                    JLabel label = new JLabel("Answered: " + model.redact(question.answer()));
                    label.putClientProperty("html.disable", Boolean.TRUE);
                    content.add(left(label));
                }
                if (question.note() != null) content.add(left(new JLabel(question.note())));
            } else {
                JPanel choices = new JPanel(new WrapLayout(6, 4, null));
                choices.setOpaque(false);
                List<javax.swing.JCheckBox> boxes = new ArrayList<>();
                for (ChatModel.Choice choice : question.choices()) {
                    String label = model.redact(choice.label());
                    javax.swing.AbstractButton b = question.multiSelect() ? new javax.swing.JCheckBox(label) : new JButton(label);
                    b.putClientProperty("html.disable", Boolean.TRUE);
                    b.setName("choice:" + choice.label());
                    if (!choice.description().isBlank()) b.setToolTipText(plainTip(model.redact(choice.description())));
                    if (b instanceof javax.swing.JCheckBox box) {
                        box.setOpaque(false);
                        boxes.add(box);
                    } else {
                        b.addActionListener(e -> answer(choice.label()));
                    }
                    choices.add(b);
                }
                content.add(left(choices));
                if (question.multiSelect()) {
                    JButton send = new JButton("Send");
                    send.setName("sendChoices");
                    send.setEnabled(false);
                    for (javax.swing.JCheckBox box : boxes) {
                        box.addItemListener(e -> send.setEnabled(boxes.stream().anyMatch(javax.swing.JCheckBox::isSelected)));
                    }
                    send.addActionListener(e -> {
                        List<String> picked = new ArrayList<>();
                        for (int i = 0; i < boxes.size(); i++) {
                            if (boxes.get(i).isSelected()) picked.add(question.choices().get(i).label());
                        }
                        if (!picked.isEmpty()) answer(multiAnswer(picked));
                    });
                    JPanel line = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 2));
                    line.setOpaque(false);
                    line.add(send);
                    content.add(left(line));
                }
                if (question.other()) {
                    javax.swing.JTextField field = new javax.swing.JTextField(20);
                    field.setName("otherAnswer");
                    field.setToolTipText("Write an answer of your own and press Enter");
                    JButton send = new JButton("Send");
                    send.setName("sendOther");
                    Runnable sendOther = () -> {
                        if (!field.getText().isBlank()) answer(field.getText());
                    };
                    field.addActionListener(e -> sendOther.run());
                    send.addActionListener(e -> sendOther.run());
                    JPanel line = new JPanel(new BorderLayout(6, 0));
                    line.setOpaque(false);
                    line.add(new JLabel("Other:"), BorderLayout.WEST);
                    line.add(field, BorderLayout.CENTER);
                    line.add(send, BorderLayout.EAST);
                    content.add(left(line));
                }
            }
            content.revalidate();
        }

        private void answer(String answer) {
            answerQuestion.accept(question, answer);
        }
    }

    /** The agent needs the user to log in: its own login methods as buttons, terminal ones explained. */
    private final class AuthView extends View {
        private final ChatModel.AuthRequest request;
        private final JPanel content = new JPanel();

        AuthView(ChatModel.AuthRequest request) {
            super(request);
            this.request = request;
            content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
            content.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ACCENT),
                BorderFactory.createEmptyBorder(6, 8, 6, 8)));
            row.add(content, BorderLayout.CENTER);
        }

        @Override
        void draw() {
            content.removeAll();
            content.add(left(textArea(request.done() ? "Logging in…" : "The agent needs you to log in first.", null)));
            if (!request.done()) {
                for (ChatModel.AuthMethod method : request.methods()) {
                    if (method.terminal()) {
                        content.add(left(textArea(model.redact(method.name()) + ": log in with the agent in a terminal (in Tools > "
                            + "Connect an AI agent, set Run the agent to In a terminal and open it), then come back and start "
                            + "a new conversation.", null)));
                    } else {
                        JButton b = new JButton(model.redact(method.name()));
                        b.putClientProperty("html.disable", Boolean.TRUE);
                        if (!method.description().isBlank()) b.setToolTipText(plainTip(model.redact(method.description())));
                        b.addActionListener(e -> session.authenticate(request, method));
                        JPanel line = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 2));
                        line.add(b);
                        content.add(left(line));
                    }
                }
            }
            content.revalidate();
        }
    }

    private static JComponent left(JComponent c) {
        c.setAlignmentX(LEFT_ALIGNMENT);
        return c;
    }

    /** A read-only, wrapping text (never HTML), in {@code color} or the label color. */
    private static JTextArea textArea(String text, Color color) {
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setOpaque(false);
        area.setBorder(BorderFactory.createEmptyBorder());
        area.setFont(UIManager.getFont("Label.font"));
        area.setForeground(color != null ? color : UIManager.getColor("Label.foreground"));
        return area;
    }
}
