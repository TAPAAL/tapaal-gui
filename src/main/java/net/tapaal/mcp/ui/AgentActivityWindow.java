package net.tapaal.mcp.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.MouseEvent;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import net.tapaal.mcp.server.AgentActivity;
import net.tapaal.mcp.server.McpServerController;
import pipe.gui.TAPAALGUI;

/**
 * The agent's activity log: the agent's state (as the status bar's pill) with Stop agent / Let the agent continue and
 * what stopping does, then its last {@link AgentActivity#CAPACITY} tool calls, newest first, with Clear log. Non-modal;
 * opened from the status bar's agent indicator. Call on the EDT.
 */
public final class AgentActivityWindow extends JDialog {
    private static final String[] COLUMNS = {"Time", "Tool", "Net", "Arguments", "Duration", "Result", "Error"};
    /** Width, in pixels, that the explanation is wrapped to. */
    private static final int TEXT_WIDTH = 620;
    static final String STOP_HELP = "Stop agent refuses the agent's further tool calls, telling it that you stopped it, and "
        + "ends its running verification and random simulation. A call already running finishes first, so an edit is never "
        + "left half done. The same button, then Let the agent continue, lifts the stop.";
    static final String LOG_HELP = "The tool calls the agent made to TAPAAL, newest first (the last " + AgentActivity.CAPACITY
        + "). Point at a cell to see all of it.";
    private static final Color ERROR_COLOR = new Color(0xC6, 0x28, 0x28);
    private static AgentActivityWindow instance;

    private final AgentActivity activity = McpServerController.getInstance().activity();
    private final AtomicBoolean pending = new AtomicBoolean();
    private AgentActivityIndicator.Look look = AgentActivityIndicator.Look.IDLE;
    /** The agent's state, as a pill in the state's color like the status bar's. */
    private final JLabel statusLabel = new JLabel() {
        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(look.background);
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
            g2.dispose();
            super.paintComponent(g);
        }
    };
    /** Stop agent, or Let the agent continue once it is stopped. */
    private final JButton stopButton = new JButton("Let the agent continue");
    private final CallsModel model = new CallsModel();

    /** Shows the window, creating it on first use. */
    public static void showWindow() {
        if (instance == null) {
            instance = new AgentActivityWindow(TAPAALGUI.getApp());
        }
        instance.refresh();
        instance.setVisible(true);
        instance.toFront();
    }

    /** "850 ms", "2.4 s" or "3 min 5 s". */
    static String duration(long millis) {
        if (millis < 1000) return millis + " ms";
        if (millis < 60_000) return String.format(Locale.ROOT, "%.1f s", millis / 1000.0);
        return (millis / 60_000) + " min " + (millis % 60_000) / 1000 + " s";
    }

    private AgentActivityWindow(JFrame owner) {
        super(owner, "Agent activity", false);
        setDefaultCloseOperation(HIDE_ON_CLOSE);

        // The agent's state and the stop controls, with what stopping does.
        JPanel top = new JPanel(new GridBagLayout());
        top.setBorder(BorderFactory.createEmptyBorder(10, 12, 6, 12));
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.gridy = 0;
        statusLabel.setFont(statusLabel.getFont().deriveFont(Font.BOLD));
        statusLabel.setForeground(Color.BLACK); // dark text on the light pill, also with a dark look and feel
        statusLabel.setBorder(BorderFactory.createEmptyBorder(2, 10, 2, 10));
        top.add(statusLabel, c);
        c.gridx = 1;
        c.weightx = 1;
        top.add(new JLabel(), c);
        c.gridx = 2;
        c.weightx = 0;
        c.anchor = GridBagConstraints.EAST;
        JPanel stopButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        // Its tooltip is made when shown, so it follows Run the agent in Connect an AI agent.
        JButton terminalButton = new JButton(AgentLauncher.TITLE) {
            @Override
            public String getToolTipText() {
                return openTooltip();
            }
        };
        terminalButton.setToolTipText(openTooltip()); // registers it for tooltips
        terminalButton.addActionListener(e -> {
            AgentLauncher.open(this);
        });
        // As wide as its longer text, so the row does not shift when it toggles.
        stopButton.setPreferredSize(stopButton.getPreferredSize());
        stopButton.setText("Stop agent");
        stopButtons.add(stopButton);
        stopButtons.add(terminalButton);
        top.add(stopButtons, c);
        c.gridx = 0;
        c.gridy = 1;
        c.gridwidth = 3;
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(6, 2, 0, 0);
        top.add(help(STOP_HELP), c);

        // The log.
        JTable table = new JTable(model) {
            @Override
            public String getToolTipText(MouseEvent e) {
                int row = rowAtPoint(e.getPoint());
                int column = columnAtPoint(e.getPoint());
                if (row < 0 || column < 0) return null;
                Object value = getValueAt(row, column);
                String text = value == null ? "" : value.toString();
                return text.isEmpty() ? null : "<html><body style='width: 420px'>" + escape(text) + "</body></html>";
            }

            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (getRowCount() == 0) {
                    g.setColor(UIManager.getColor("Label.disabledForeground") == null ? Color.GRAY : UIManager.getColor("Label.disabledForeground"));
                    String empty = "No tool calls yet.";
                    int w = g.getFontMetrics().stringWidth(empty);
                    g.drawString(empty, (getWidth() - w) / 2, 40);
                }
            }
        };
        table.setFillsViewportHeight(true);
        table.setAutoCreateRowSorter(false);
        int[] widths = {70, 110, 130, 260, 70, 320, 50};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        // Tool and net names come from agents and files: shown as text, never as HTML.
        DefaultTableCellRenderer plain = new DefaultTableCellRenderer();
        plain.putClientProperty("html.disable", Boolean.TRUE);
        table.setDefaultRenderer(Object.class, plain);
        table.setDefaultRenderer(String.class, plain);
        table.setDefaultRenderer(Number.class, plain);
        DefaultTableCellRenderer right = new DefaultTableCellRenderer();
        right.putClientProperty("html.disable", Boolean.TRUE);
        right.setHorizontalAlignment(SwingConstants.RIGHT);
        table.getColumnModel().getColumn(4).setCellRenderer(right);
        table.getColumnModel().getColumn(6).setCellRenderer(new DefaultTableCellRenderer() {
            {
                putClientProperty("html.disable", Boolean.TRUE);
            }

            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int column) {
                Component cell = super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                if (!selected) cell.setForeground(ERROR_COLOR);
                setFont(getFont().deriveFont(Font.BOLD));
                return cell;
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(900, 320));
        JPanel log = new JPanel(new BorderLayout(0, 4));
        log.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8),
            BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder("Recent tool calls"), BorderFactory.createEmptyBorder(2, 4, 4, 4))));
        log.add(help(LOG_HELP), BorderLayout.NORTH);
        log.add(scroll, BorderLayout.CENTER);

        // Clear log apart from Close, so it is not taken for closing.
        JPanel buttons = new JPanel(new BorderLayout());
        buttons.setBorder(BorderFactory.createEmptyBorder(4, 12, 8, 12));
        JButton clearButton = new JButton("Clear log");
        clearButton.setToolTipText("Empty this list; it does not affect the agent or the net");
        JButton closeButton = new JButton("Close");
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.add(clearButton);
        JPanel rightButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        rightButtons.add(closeButton);
        buttons.add(left, BorderLayout.WEST);
        buttons.add(rightButtons, BorderLayout.EAST);
        getRootPane().setDefaultButton(closeButton);

        stopButton.addActionListener(e -> {
            if (activity.isStopped()) {
                activity.letContinue();
            } else {
                activity.stopAgent();
                AgentChat.cancelRunningTurn();
            }
        });
        clearButton.addActionListener(e -> activity.clear());
        closeButton.addActionListener(e -> setVisible(false));

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(top, BorderLayout.NORTH);
        getContentPane().add(log, BorderLayout.CENTER);
        getContentPane().add(buttons, BorderLayout.SOUTH);

        activity.addListener(() -> {
            if (pending.compareAndSet(false, true)) {
                SwingUtilities.invokeLater(() -> {
                    pending.set(false);
                    if (isVisible()) refresh();
                });
            }
        });
        pack();
        setLocationRelativeTo(owner);
    }

    private void refresh() {
        String status = McpServerController.getInstance().isRunning()
            ? activity.status(System.currentTimeMillis()) : "Agent endpoint is off (Tools > Connect an AI agent)";
        String client = activity.clientName();
        statusLabel.setText(client == null ? status : status + " (" + client + ")");
        long now = System.currentTimeMillis();
        look = AgentActivityIndicator.look(activity.isStopped(), status.startsWith("Agent: working"), activity.connected(now));
        statusLabel.repaint();
        boolean stopped = activity.isStopped();
        stopButton.setText(stopped ? "Let the agent continue" : "Stop agent");
        stopButton.setToolTipText(stopped ? "Let the agent's tool calls through again"
            : "Refuse the agent's further tool calls and end its running verification; a call already running finishes");
        model.set(activity.recent());
    }

    /** What Open AI agent does now, with where else to find it. */
    static String openTooltip() {
        return AgentLauncher.describe() + " (Tools > " + AgentLauncher.TITLE + ", "
            + AgentTerminal.shortcutText(System.getProperty("os.name", "")) + ")";
    }

    /** A wrapped, muted explanation. */
    private static JLabel help(String text) {
        JLabel label = new JLabel("<html><body style='width: " + TEXT_WIDTH + "px'>" + escape(text) + "</body></html>");
        Color muted = UIManager.getColor("Label.disabledForeground");
        if (muted != null) label.setForeground(muted.darker());
        return label;
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static final class CallsModel extends AbstractTableModel {
        private final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss");
        private List<AgentActivity.Call> calls = List.of();

        void set(List<AgentActivity.Call> calls) {
            this.calls = calls;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return calls.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            AgentActivity.Call c = calls.get(row);
            return switch (column) {
                case 0 -> time.format(new Date(c.startedAt()));
                case 1 -> c.tool();
                case 2 -> c.net();
                case 3 -> c.arguments();
                case 4 -> duration(c.durationMillis());
                case 5 -> c.result();
                default -> c.error() ? "error" : "";
            };
        }
    }
}
