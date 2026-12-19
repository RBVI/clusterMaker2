package edu.ucsf.rbvi.clusterMaker2.internal.treeview.dendroview;

import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Observable;
import java.util.Observer;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;

import org.cytoscape.model.CyColumn;
import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.CyTable;

import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.treeview.HeaderInfo;
import edu.ucsf.rbvi.clusterMaker2.internal.utils.ModelUtils;

/**
 * The controls for cutting the row tree into groups, and saving the groups to a node column
 */
class TreeCutPanel extends JPanel implements Observer {
	private static final String DEFAULT_COLUMN = "Tree Group";

	private final TreeCut cut;
	private final CyNetwork network;
	private final HeaderInfo rows;

	private final JSpinner count = new JSpinner(new SpinnerNumberModel(1, 1, 1, 1));
	private final JButton automatic = new JButton("Cut Automatically");
	private final JButton clear = new JButton("Clear");
	private final JButton save = new JButton("Save Groups...");
	private boolean updating = false;

	TreeCutPanel(TreeCut cut, CyNetwork network, HeaderInfo rows) {
		super(new FlowLayout(FlowLayout.CENTER, 5, 2));
		this.cut = cut;
		this.network = network;
		this.rows = rows;

		automatic.setToolTipText("Cut the row tree where the distance between merged groups jumps the most");
		count.setToolTipText("The number of groups to cut the row tree into");
		save.setToolTipText("Save the label of each node's group to a node column");
		((JSpinner.DefaultEditor)count.getEditor()).getTextField().setColumns(4);

		automatic.addActionListener(e -> cut.setAutomatic());
		clear.addActionListener(e -> cut.clear());
		save.addActionListener(e -> askAndSave());
		count.addChangeListener(e -> {
			if (updating) return;
			cut.setGroupCount((Integer)count.getValue());
		});

		add(new JLabel("Row tree:"));
		add(automatic);
		add(new JLabel("Groups:"));
		add(count);
		add(clear);
		add(save);

		cut.addObserver(this);
		update(cut, null);
	}

	@Override
	public void update(Observable o, Object arg) {
		updating = true;
		((SpinnerNumberModel)count.getModel()).setMaximum(cut.getMaxGroups());
		count.setValue(Math.max(1, cut.getGroups().size()));
		updating = false;
		boolean isCut = cut.getHeight() != null;
		count.setEnabled(cut.canCut());
		automatic.setEnabled(cut.canCut());
		clear.setEnabled(isCut);
		save.setEnabled(isCut);
	}

	private void askAndSave() {
		String column = (String)JOptionPane.showInputDialog(this, "Save the group labels to this node column:", 
		                                                    "Save Groups", JOptionPane.PLAIN_MESSAGE, 
		                                                    null, null, DEFAULT_COLUMN);
		if (column == null || column.trim().isEmpty()) return;
		column = column.trim();

		CyColumn existing = network.getDefaultNodeTable().getColumn(column);
		if (existing != null) {
			if (!existing.getType().equals(String.class) || existing.isImmutable() 
			    || column.equalsIgnoreCase(CyNetwork.NAME) || column.equals("shared name")) {
				JOptionPane.showMessageDialog(this, "The column \""+column+"\" can't be used for labels.  "
				                              +"Please choose another name.", "Save Groups", JOptionPane.ERROR_MESSAGE);
				return;
			}
			if (JOptionPane.showConfirmDialog(this, "Replace the values in the column \""+column+"\"?", 
			                                  "Save Groups", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION)
				return;
		}

		int saved;
		try {
			saved = saveGroups(cut, network, rows, column);
		} catch (RuntimeException e) {
			JOptionPane.showMessageDialog(this, "Unable to save the groups: "+e.getMessage(), 
			                              "Save Groups", JOptionPane.ERROR_MESSAGE);
			return;
		}
		JOptionPane.showMessageDialog(this, "Saved the groups of "+saved+" nodes to \""+column+"\"", 
		                              "Save Groups", JOptionPane.INFORMATION_MESSAGE);
	}

	/**
	 * Save the group labels to a node column, and the cut itself to the network so that
	 * it's there the next time the tree is shown.
	 *
	 * @return the number of nodes that are in a group
	 */
	static int saveGroups(TreeCut cut, CyNetwork network, HeaderInfo rows, String column) {
		Map<String, String> labels = new HashMap<>();
		for (TreeCut.Group group: cut.getGroups())
			for (int i = group.getMinIndex(); i <= group.getMaxIndex(); i++)
				labels.put(rows.getHeader(i)[0], group.getLabel());

		CyTable table = network.getDefaultNodeTable();
		if (table.getColumn(column) == null)
			table.createColumn(column, String.class, false);
		int saved = 0;
		for (CyNode node: network.getNodeList()) {
			String label = labels.get(ModelUtils.getNodeName(network, node));
			if (label != null) saved++;
			// Nodes that aren't in the tree may have a label from an earlier cut
			network.getRow(node).set(column, label);
		}

		List<String> state = new ArrayList<>(cut.save());
		ModelUtils.createAndSetLocal(network, network, ClusterManager.TREE_CUT_ATTRIBUTE, 
		                             state, List.class, String.class);
		return saved;
	}

	static void restoreCut(TreeCut cut, CyNetwork network) {
		if (ModelUtils.hasAttributeLocal(network, network, ClusterManager.TREE_CUT_ATTRIBUTE))
			cut.restore(network.getRow(network, CyNetwork.LOCAL_ATTRS)
			                   .getList(ClusterManager.TREE_CUT_ATTRIBUTE, String.class));
	}
}
