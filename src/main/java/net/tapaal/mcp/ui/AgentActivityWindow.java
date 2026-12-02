package net.tapaal.mcp.ui;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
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
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;

import net.tapaal.mcp.server.AgentActivity;
import net.tapaal.mcp.server.McpServerController;
import pipe.gui.TAPAALGUI;

/**
 * The agent's activity log: its last {@link AgentActivity#CAPACITY} tool calls, newest first, with Stop agent / Let the
 * agent continue and Clear. Non-modal; opened from the status bar's agent indicator. Call on the EDT.
 */
public final class AgentActivityWindow extends JDialog {
    private static final String[] COLUMNS = {"Time", "Tool", "Net", "Arguments", "Duration", "Result", "Error"};
    private static AgentActivityWindow instance;

    private final AgentActivity activity = McpServerController.getInstance().activity();
    private final AtomicBoolean pending = new AtomicBoolean();
    private final JLabel statusLabel = new JLabel();
    private final JButton stopButton = new JButton("Stop agent");
    private final JButton continueButton = new JButton("Let the agent continue");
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

        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));
        top.add(statusLabel, BorderLayout.NORTH);
        top.add(new JLabel("<html>Stop agent makes every further tool call tell the agent that you stopped it, and stops "
            + "its verification and random simulation steps. A call already running finishes first, so an edit is never "
            + "left half done.</html>"), BorderLayout.CENTER);

        JTable table = new JTable(model);
        table.setFillsViewportHeight(true);
        table.setAutoCreateRowSorter(false);
        int[] widths = {70, 120, 120, 260, 70, 320, 50};
        for (int i = 0; i < widths.length; i++) {
            table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(900, 320));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton clearButton = new JButton("Clear");
        JButton closeButton = new JButton("Close");
        buttons.add(stopButton);
        buttons.add(continueButton);
        buttons.add(clearButton);
        buttons.add(closeButton);

        stopButton.setToolTipText("Every further tool call tells the agent you stopped it; a call already running finishes");
        stopButton.addActionListener(e -> activity.stopAgent());
        continueButton.addActionListener(e -> activity.letContinue());
        clearButton.addActionListener(e -> activity.clear());
        closeButton.addActionListener(e -> setVisible(false));

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(top, BorderLayout.NORTH);
        getContentPane().add(scroll, BorderLayout.CENTER);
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
            ? activity.status(System.currentTimeMillis()) : "Agent endpoint is off (Tools > Connect an AI agent…)";
        String client = activity.clientName();
        statusLabel.setText(client == null ? status : status + " (" + client + ")");
        stopButton.setEnabled(!activity.isStopped());
        continueButton.setEnabled(activity.isStopped());
        model.set(activity.recent());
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
