package net.tapaal.gui.petrinet.widgets;

import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.ComponentEvent;
import java.awt.event.ComponentListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;

import net.tapaal.gui.petrinet.undo.MoveElementDownCommand;
import net.tapaal.gui.petrinet.undo.MoveElementUpCommand;
import net.tapaal.resourcemanager.ResourceManager;
import net.tapaal.gui.petrinet.verification.TAPNQuery;
import net.tapaal.gui.petrinet.verification.TAPNQuery.QueryCategory;
import pipe.gui.MessengerImpl;
import pipe.gui.TAPAALGUI;
import net.tapaal.gui.petrinet.dialog.QueryDialog;
import net.tapaal.gui.petrinet.verification.Verifier;
import net.tapaal.gui.petrinet.undo.RemoveQueriesCommand;
import pipe.gui.petrinet.undo.UndoManager;
import net.tapaal.gui.petrinet.dialog.QueryDialog.QueryDialogueOption;
import dk.aau.cs.Messenger;
import dk.aau.cs.io.LoadedModel;
import dk.aau.cs.model.tapn.Constant;
import dk.aau.cs.model.tapn.RealConstant;
import dk.aau.cs.model.tapn.TimedArcPetriNetNetwork;
import net.tapaal.gui.petrinet.TAPNLens;
import net.tapaal.gui.petrinet.dialog.BatchProcessingDialog;
import pipe.gui.petrinet.PetriNetTab;
import net.tapaal.gui.petrinet.undo.Command;
import net.tapaal.gui.petrinet.undo.SortQueriesCommand;
import net.tapaal.gui.swingcomponents.NonsearchableJList;
import dk.aau.cs.translations.ReductionOption;
import dk.aau.cs.util.Require;
import javax.swing.JOptionPane;

public class QueryPane extends JPanel implements SidePane {

	private final JPanel queryCollectionPanel;
	private final JPanel buttonsPanel;

	private final DefaultListModel<TAPNQuery> listModel;
	private final JList<TAPNQuery> queryList;
    private JScrollPane queryScroller;
	private final Messenger messenger =  new MessengerImpl();

	private JButton addQueryButton;
	private JButton editQueryButton;
	private JButton verifyButton;

	private JButton removeQueryButton;
	private final PetriNetTab tabContent;
	private final UndoManager undoManager;
	private JButton moveUpButton;
	private JButton moveDownButton;
	private JButton sortButton;
	private static List<File> tempFiles = new ArrayList<>();

	private static final String toolTipNewQuery = "Create a new query";
	private static final String toolTipEditQuery="Edit the selected query";
	private static final String toolTipRemoveQuery="Remove the selected query";
	private static final String toolTipVerifyQuery="Verify the selected query";
	private static final String toolTipSortQueries="Sort the queries alphabetically";
	private final static String toolTipMoveUp = "Move the selected query up; only one query can be moved at a time";
	private final static String toolTipMoveDown = "Move the selected query down; only one query can be moved at a time";

	//private static final String toolTipQueryPane = "Here you can manage queries. Queries can explore properties of the Net.";

	public QueryPane(PetriNetTab tabContent) {
		this.tabContent = tabContent;
		undoManager = tabContent.getUndoManager();
		queryCollectionPanel = new JPanel(new GridBagLayout());
		buttonsPanel = new JPanel(new GridBagLayout());
		listModel = new DefaultListModel();

		listModel.addListDataListener(new ListDataListener() {
			public void contentsChanged(ListDataEvent arg0) {
			}

			public void intervalAdded(ListDataEvent arg0) {
				queryList.setSelectedIndex(arg0.getIndex0());
				queryList.ensureIndexIsVisible(arg0.getIndex0());
			}

			public void intervalRemoved(ListDataEvent arg0) {
				int index = (arg0.getIndex0() == 0) ? 0 : (arg0.getIndex0() - 1);
				queryList.setSelectedIndex(index);
				queryList.ensureIndexIsVisible(index);
			}
		});

		queryList = new NonsearchableJList<>(listModel);
		queryList.setCellRenderer(new QueryCellRenderer());
		queryList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
		queryList.addListSelectionListener(e -> {
			if (!(e.getValueIsAdjusting())) {
				queryList.ensureIndexIsVisible(queryList.getSelectedIndex());
				updateQueryButtons();
			}
		});
		queryList.addMouseListener(new MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent arg0) {
				if (!queryList.isSelectionEmpty()) {
					if (arg0.getButton() == MouseEvent.BUTTON1
							&& arg0.getClickCount() == 2) {
						int index = queryList.locationToIndex(arg0.getPoint());
						queryList.ensureIndexIsVisible(index);

						showEditDialog();
					}
				}
			}
		});

		addQueriesComponents();
		addButtons();

		setLayout(new BorderLayout());
		this.add(queryCollectionPanel, BorderLayout.CENTER);
		this.add(buttonsPanel, BorderLayout.PAGE_END);
		//this.setToolTipText(toolTipQueryPane);
		setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder("Queries"), BorderFactory.createEmptyBorder(3, 3, 3, 3)));
		this.setToolTipText("List of verification queries (double click to edit)");

		this.addComponentListener(new ComponentListener() {
			final int minimumHegiht = QueryPane.this.getMinimumSize().height;
			public void componentShown(ComponentEvent e) {}

			public void componentResized(ComponentEvent e) {
                sortButton.setVisible(QueryPane.this.getSize().height > minimumHegiht);
			}

			public void componentMoved(ComponentEvent e) {}

			public void componentHidden(ComponentEvent e) {}
		});

		this.setMinimumSize(new Dimension(this.getMinimumSize().width, this.getMinimumSize().height - sortButton.getMinimumSize().height));
	}
	
	public void updateQueryButtons() {
		TAPNQuery query = queryList.getSelectedValue();
		if (queryList.getSelectedIndex() == -1 || !query.isActive()) {
			editQueryButton.setEnabled(false);
			verifyButton.setEnabled(false);
			removeQueryButton.setEnabled(false);
			sortButton.setEnabled(false);
		} else {
			editQueryButton.setEnabled(true);
			verifyButton.setEnabled(true);
			removeQueryButton.setEnabled(true);
			sortButton.setEnabled(true);
		}
		if(queryList.getModel().getSize() >= 2)
			sortButton.setEnabled(true);
		else
			sortButton.setEnabled(false);
		
		int index = queryList.getSelectedIndex();
		if(index > 0 && queryList.getSelectedIndices().length == 1)
			moveUpButton.setEnabled(true);
		else
			moveUpButton.setEnabled(false);


		if(index < listModel.size()-1 && queryList.getSelectedIndices().length == 1)
			moveDownButton.setEnabled(true);
		else
			moveDownButton.setEnabled(false);
	}

	private void addQueriesComponents() {
		queryScroller = new JScrollPane(queryList);

		GridBagConstraints gbc = new GridBagConstraints();
		gbc.gridx = 0;
		gbc.gridy = 0;
		gbc.gridheight = 3;
		gbc.weightx = 1;
		gbc.weighty = 1;
		gbc.fill = GridBagConstraints.BOTH;
		gbc.anchor = GridBagConstraints.NORTHWEST;
		queryCollectionPanel.add(queryScroller, gbc);

		moveUpButton = new JButton(ResourceManager.getIcon("Up.png"));
		moveUpButton.setMargin(new Insets(2,2,2,2));
		moveUpButton.setEnabled(false);
		moveUpButton.setToolTipText(toolTipMoveUp);
		moveUpButton.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				int index = queryList.getSelectedIndex();

				if(index > 0 && queryList.getSelectedIndices().length == 1) {
                    Command c = new MoveElementUpCommand(QueryPane.this, index, index-1);
                    undoManager.addNewEdit(c);
                    c.redo();
					queryList.setSelectedIndex(index-1);
				}
				else
					moveUpButton.setEnabled(false);
			}
		});

		gbc = new GridBagConstraints();
		gbc.gridx = 1;
		gbc.gridy = 0;
		gbc.anchor = GridBagConstraints.SOUTH;
		queryCollectionPanel.add(moveUpButton,gbc);

		moveDownButton = new JButton(ResourceManager.getIcon("Down.png"));
		moveDownButton.setMargin(new Insets(2,2,2,2));
		moveDownButton.setEnabled(false);
		moveDownButton.setToolTipText(toolTipMoveDown);
		moveDownButton.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
                int index = queryList.getSelectedIndex();

                if(index < listModel.size()-1 && queryList.getSelectedIndices().length == 1) {
                    Command c = new MoveElementDownCommand(QueryPane.this, index, index+1);
                    undoManager.addNewEdit(c);
                    c.redo();
                    queryList.setSelectedIndex(index+1);
                }
                else
                    moveDownButton.setEnabled(false);

			}
		});

		gbc = new GridBagConstraints();
		gbc.gridx = 1;
		gbc.gridy = 1;
		gbc.anchor = GridBagConstraints.NORTH;
		queryCollectionPanel.add(moveDownButton,gbc);

		//Sort button
		sortButton = new JButton(ResourceManager.getIcon("Sort.png"));
		sortButton.setMargin(new Insets(2,2,2,2));
		sortButton.setToolTipText(toolTipSortQueries);
		sortButton.setEnabled(false);
		sortButton.addActionListener(e -> {
			Command c = new SortQueriesCommand(listModel);
			undoManager.addNewEdit(c);
			c.redo();
		});

		gbc = new GridBagConstraints();
		gbc.gridx = 1;
		gbc.gridy = 2;
		gbc.fill = GridBagConstraints.HORIZONTAL;
		gbc.anchor = GridBagConstraints.NORTH;
		queryCollectionPanel.add(sortButton,gbc);
	}

	private void addButtons() {
		editQueryButton = new JButton("Edit");
		editQueryButton.setEnabled(false);
		editQueryButton.setToolTipText(toolTipEditQuery);
		Dimension dimension = new Dimension(82, 23);
		editQueryButton.setPreferredSize(dimension);
		editQueryButton.addActionListener(e -> {
			if(queryList.getSelectedIndices().length == 1)
				showEditDialog();
			else
				messenger.displayErrorMessage("It is only possible to edit 1 query at a time. Only verification can be done with multiple queries.");
		});
		GridBagConstraints gbc = new GridBagConstraints();
		gbc.gridx = 1;
		gbc.gridy = 0;
		gbc.anchor = GridBagConstraints.WEST;
		buttonsPanel.add(editQueryButton, gbc);

		verifyButton = new JButton("Verify");
		verifyButton.setEnabled(false);
		verifyButton.setToolTipText(toolTipVerifyQuery);
		verifyButton.setPreferredSize(dimension);
		verifyButton.addActionListener(e -> verifyQuery());
		gbc = new GridBagConstraints();
		gbc.gridx = 0;
		gbc.gridy = 0;
		gbc.anchor = GridBagConstraints.WEST;
		buttonsPanel.add(verifyButton, gbc);

		removeQueryButton = new JButton("Remove");
		removeQueryButton.setEnabled(false);
		removeQueryButton.setToolTipText(toolTipRemoveQuery);
		removeQueryButton.setPreferredSize(dimension);
		removeQueryButton.addActionListener(e -> removeQueries());
		gbc = new GridBagConstraints();
		gbc.gridx = 0;
		gbc.gridy = 1;
		gbc.anchor = GridBagConstraints.WEST;
		buttonsPanel.add(removeQueryButton, gbc);

		addQueryButton = new JButton("New");
		addQueryButton.setPreferredSize(dimension);
		addQueryButton.setToolTipText(toolTipNewQuery);
		addQueryButton.addActionListener(new ActionListener() {

		    public void actionPerformed(ActionEvent e) {
                TimedArcPetriNetNetwork network = tabContent.network();
                TAPNLens lens = tabContent.getLens();

                if (lens.isStochastic() && !network.isNonStrict()) {
                    JOptionPane.showMessageDialog(TAPAALGUI.getApp(), "SMC queries are only allowed for models with nonstrict intervals.", "Error", JOptionPane.ERROR_MESSAGE);
                    return;
                }

				QueryDialog.showQueryDialogue(QueryDialogueOption.Save, null, network, tabContent.getGuiModels(), lens, tabContent);
				updateQueryButtons();
			}
		});

		gbc = new GridBagConstraints();
		gbc.gridx = 1;
		gbc.gridy = 1;
		gbc.anchor = GridBagConstraints.WEST;
		buttonsPanel.add(addQueryButton, gbc);
	}

    public UndoManager getUndoManager() {
        return undoManager;
    }

	private void swapQueries(int currentIndex, int newIndex) {
		TAPNQuery temp = listModel.get(currentIndex);
		listModel.set(currentIndex, listModel.get(newIndex));
		listModel.set(newIndex, temp);
	}
	
	private void removeQueries() {
		undoManager.addNewEdit(new RemoveQueriesCommand(queryList.getSelectedValuesList(), tabContent));
		if(listModel.getSize() > 0 && isQueryPossible()){
			for(Object o : queryList.getSelectedValuesList()) {
				listModel.removeElement(o);
			}
			updateQueryButtons();
		}
	}

	public void showEditDialog() {
		TAPNQuery q = queryList.getSelectedValue();
		TAPNQuery newQuery;

		if(q.isActive()) {
            newQuery = QueryDialog.showQueryDialogue(QueryDialogueOption.Save, q, tabContent.network(), tabContent.getGuiModels(), tabContent.getLens(), tabContent);

			if (newQuery != null)
				updateQuery(q, newQuery);
		}
	}

	public void addQuery(TAPNQuery query) {
		listModel.addElement(query);
	}

	private void updateQuery(TAPNQuery oldQuery, TAPNQuery newQuery) {
		newQuery.setActive(oldQuery.isActive());
		newQuery.setUid(oldQuery.getUid());
		listModel.set(listModel.indexOf(oldQuery), newQuery);
	}

	public Iterable<TAPNQuery> getQueries() {
		ArrayList<TAPNQuery> queries = new ArrayList<TAPNQuery>();

		for (int i = 0; i < listModel.size(); ++i) {
			queries.add(listModel.get(i));
		}

		return queries;
	}

	public void setQueries(Iterable<TAPNQuery> queries) {
		Require.that(queries != null, "Queries cannot be null");

		listModel.removeAllElements();

		for (TAPNQuery query : queries) {
			listModel.addElement(query);
		}
	}

	public void removeQuery(TAPNQuery queryToRemove) {
		listModel.removeElement(queryToRemove);
	}

	/** The last result an agent got for a query (shown in its tooltip) while the query is unchanged, or null. Set by the agent tools; call on the EDT. */
	private static java.util.function.Function<TAPNQuery, String> agentResultNote = query -> null;

	public static void setAgentResultNote(java.util.function.Function<TAPNQuery, String> note) {
		agentResultNote = note == null ? query -> null : note;
	}

	/** An agent's highlight of a query: its badge numbers (like "2" or "2, 5") and the passages of its text to emphasise. */
	public record AgentMark(String badges, List<String> passages) {
	}

	/** The agent's highlight of a query, or null. Set by the agent tools; call on the EDT. */
	private java.util.function.Function<TAPNQuery, AgentMark> agentMarks = query -> null;

	public void setAgentMarks(java.util.function.Function<TAPNQuery, AgentMark> marks) {
		agentMarks = marks == null ? query -> null : marks;
		queryList.repaint();
	}

	/** Repaints the agent's marks after the net changed (they may now show differently). */
	public void repaintAgentMarks() {
		queryList.repaint();
	}

	/**
	 * The query as HTML (without the html tags) with every occurrence of the passages in bold and underlined, wrapped
	 * like TAPAAL's query tooltip (a line break at the first space after every 100 characters). The passages are found
	 * in the raw text and overlapping ones merged, so a passage never matches the markup or splits an entity.
	 */
	/**
	 * Where {@code passage} occurs in {@code query} from {@code from} on, or -1. A passage starting or ending with a name
	 * matches only whole names: "Sender_A" is not found in "Sender.Sender_A", nor "P1" in "P10".
	 */
	public static int passageAt(String query, String passage, int from) {
		if (passage == null || passage.isEmpty()) return -1;
		for (int at = query.indexOf(passage, from); at >= 0; at = query.indexOf(passage, at + 1)) {
			int end = at + passage.length();
			boolean start = !isNameChar(passage.charAt(0)) || at == 0 || !isNameChar(query.charAt(at - 1));
			boolean finish = !isNameChar(passage.charAt(passage.length() - 1)) || end == query.length() || !isNameChar(query.charAt(end));
			if (start && finish) return at;
		}
		return -1;
	}

	/** Whether {@code passage} occurs in {@code query} (see {@link #passageAt}). */
	public static boolean containsPassage(String query, String passage) {
		return passageAt(query, passage, 0) >= 0;
	}

	private static boolean isNameChar(char c) {
		return Character.isLetterOrDigit(c) || c == '_' || c == '.';
	}

	static String markedQueryHtml(String query, List<String> passages) {
		boolean[] marked = new boolean[query.length()];
		for (String passage : passages) {
			if (passage == null || passage.isEmpty()) continue;
			for (int at = passageAt(query, passage, 0); at >= 0; at = passageAt(query, passage, at + 1)) {
				java.util.Arrays.fill(marked, at, at + passage.length(), true);
			}
		}
		java.util.Set<Integer> breaks = new java.util.HashSet<>();
		for (int i = 1; i <= query.length() / 100; i++) {
			int at = query.indexOf(' ', 100 * i);
			if (at > 0) breaks.add(at);
		}
		StringBuilder html = new StringBuilder();
		boolean open = false;
		for (int i = 0; i < query.length(); i++) {
			if (marked[i] != open) {
				html.append(open ? "</u></b>" : "<b><u>");
				open = marked[i];
			}
			if (breaks.contains(i)) html.append("<br>");
			char c = query.charAt(i);
			html.append(c == '&' ? "&amp;" : c == '<' ? "&lt;" : c == '>' ? "&gt;" : String.valueOf(c));
		}
		if (open) html.append("</u></b>");
		return html.toString();
	}

	private class QueryCellRenderer extends DefaultListCellRenderer {

		@Override
		public Component getListCellRendererComponent(JList list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
			Component superRenderer = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
			AgentMark mark = value instanceof TAPNQuery ? agentMarks.apply((TAPNQuery)value) : null;
			if(value instanceof TAPNQuery)
				setText(((TAPNQuery)value).getName());
			else
				setText("");
			// The agent's highlight badges, drawn as on the canvas
			setIcon(mark == null ? null : new net.tapaal.mcp.explain.BadgeIcon(mark.badges(), 16));
			if (isSelected) {
				setBackground(list.getSelectionBackground());
				setForeground(list.getSelectionForeground());
			} else {
				setBackground(list.getBackground());
				setForeground(list.getForeground());
			}

			setEnabled(list.isEnabled() && ((TAPNQuery)value).isActive());

			if(!isEnabled()){
                setToolTipText("This query is disabled because it contains propositions involving places from a deactivated component");
            } else {
			    String queryToolTipString = getFormattedQueryToolTipString(((TAPNQuery)value).getQuery());
			    if (mark != null && !mark.passages().isEmpty()) {
			        queryToolTipString = "<html>" + markedQueryHtml(((TAPNQuery)value).getQuery(), mark.passages()) + "</html>";
			    }
			    String note = agentResultNote.apply((TAPNQuery)value);
			    if (note != null) {
			        String query = queryToolTipString.startsWith("<html>")
			            ? queryToolTipString.substring("<html>".length(), queryToolTipString.length() - "</html>".length())
			            : escapeHtml(queryToolTipString);
			        queryToolTipString = "<html>" + query + "<br>Agent: " + escapeHtml(note) + "</html>";
			    }
                setToolTipText(queryToolTipString);
            }

			setFont(list.getFont());
			setOpaque(true);
			return superRenderer;
		}

        private static String escapeHtml(String text) {
            return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }

        private String getFormattedQueryToolTipString(String qString) {
		    int stringLength = qString.length();
		    int newLineAt = 100;
		    if (stringLength > newLineAt) {
		        int numOfLineBreaks = (int)Math.floor(stringLength / newLineAt);

                StringBuilder sb = new StringBuilder(qString);
                sb.insert(0, "<html>");

		        for(int i = 1; i <= numOfLineBreaks; i++) {
		            int newLineIndex =  sb.indexOf(" ", newLineAt * i);

                    if (newLineIndex > 0) {
                        sb.insert(newLineIndex, "<br>");
                    }
                }

                sb.insert(sb.length(), "</html>");
		        return sb.toString();
            }
            return qString;
        }
	}

	public void selectFirst() {
		queryList.setSelectedIndex(0);

	}

	public void verifyQueries(List<TAPNQuery> queries) {
		if (queries.isEmpty()) return;
		TAPNQuery query = queries.get(0);
		int NumberOfSelectedElements = queries.size();
		
		boolean isSmc = query.getCategory() == QueryCategory.SMC;

		if (isSmc && !tabContent.network().isNonStrict()) {
			JOptionPane.showMessageDialog(TAPAALGUI.getApp(), "The model has strict intervals and can therefore not be verified", "Error", JOptionPane.ERROR_MESSAGE);
			return;
		}

		boolean hasMultipleConstants = false;
		for (Constant c : tabContent.network().constants()) {
			if (c.values() != null && c.values().size() > 1) {
				hasMultipleConstants = true;
				break;
			}
		}

		for (RealConstant c : tabContent.network().realConstants()) {
			if (c.hasMultipleValues()) {
				hasMultipleConstants = true;
				break;
			}
		}

		if (NumberOfSelectedElements == 1 && !hasMultipleConstants) {
			if (query.getReductionOption() == ReductionOption.VerifyTAPN || query.getReductionOption() == ReductionOption.VerifyDTAPN || query.getReductionOption() == ReductionOption.VerifyPN || Verifier.hasNonzeroInitialTokenAges(tabContent.network()))
				Verifier.runVerifyTAPNVerification(tabContent.network(), query, null, tabContent.getGuiModels(), false, tabContent.lens);
			else
				Verifier.runUppaalVerification(tabContent.network(), query);
		} else if (NumberOfSelectedElements > 1 || hasMultipleConstants) {
			saveNetAndRunBatchProcessing(queries);
		}
	}

	private void verifyQuery() {
		List<TAPNQuery> selectedQueries = queryList.getSelectedValuesList();
		verifyQueries(selectedQueries);
	}

	private void saveNetAndRunBatchProcessing(List<TAPNQuery> selectedQueries) {
		tempFiles.clear();
		try {
			File tf = File.createTempFile(tabContent.getTabTitle(), ".xml");
			tf.deleteOnExit();
			tempFiles.add(tf);
			var model = new LoadedModel(tabContent.network(), List.of(), selectedQueries, List.of(), tabContent.getLens());
			BatchProcessingDialog.showBatchProcessingDialog(queryList, model);
		} catch (IOException e) {
			messenger.displayErrorMessage("Creation of temporary file needed for verification failed.");
		}
	}

	public static Iterable<File> getTemporaryFiles() {
		return tempFiles;
	}

	public boolean isQueryPossible() {
		return (queryList.getModel().getSize() > 0 );
	}

	public void verifySelectedQuery() {
		verifyQuery();
	}

	@Override
	public void moveUp(int index){
        swapQueries(index, index-1);
    }
    @Override
    public void moveDown(int index){
        swapQueries(index, index+1);
    }
    @Override
    public JList getJList(){
	    return queryList;
    }
}
