package edu.ucsf.rbvi.clusterMaker2.internal.treeview.dendroview;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.NetworkTestSupport;
import org.cytoscape.work.TaskMonitor;
import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.treeview.model.TreeViewModel;
import edu.ucsf.rbvi.clusterMaker2.internal.utils.ModelUtils;

public class TreeCutTest {
	// a and b, c and d, and e are well separated
	private static final String[] TREE = {
		"GROUP1X\ta\tb\t0.95", "GROUP2X\tc\td\t0.9", "GROUP3X\tGROUP1X\tGROUP2X\t0.3", "GROUP4X\tGROUP3X\te\t0.0"
	};

	private CyNetwork network;
	private TreeViewModel model;
	private LeftTreeDrawer drawer;

	private TreeCut cut(String... tree) throws Exception {
		network = new NetworkTestSupport().getNetwork();
		List<String> names = new ArrayList<>();
		network.getDefaultNodeTable().createColumn("x", Double.class, false);
		for (int i = 0; i <= tree.length; i++) {
			CyNode node = network.addNode();
			names.add(String.valueOf((char)('a'+i)));
			network.getRow(node).set(CyNetwork.NAME, names.get(i));
			network.getRow(node).set("x", (double)i);
		}
		set(ClusterManager.NODE_ORDER_ATTRIBUTE, names);
		set(ClusterManager.ARRAY_ORDER_ATTRIBUTE, Arrays.asList("x"));
		set(ClusterManager.CLUSTER_NODE_ATTRIBUTE, Arrays.asList(tree));
		ModelUtils.createAndSetLocal(network, network, ClusterManager.CLUSTER_EDGE_ATTRIBUTE, null, String.class, null);
		return load();
	}

	private void set(String column, List<String> value) {
		ModelUtils.createAndSetLocal(network, network, column, value, List.class, String.class);
	}

	private TreeCut load() throws Exception {
		model = new TreeViewModel(mock(TaskMonitor.class), network, null, mock(ClusterManager.class));
		drawer = new LeftTreeDrawer();
		drawer.setData(model.getGtrHeaderInfo(), model.getGeneHeaderInfo());
		TreeCut cut = new TreeCut(drawer);
		cut.treeChanged();
		return cut;
	}

	private static String groups(TreeCut cut) {
		StringBuilder groups = new StringBuilder();
		for (TreeCut.Group group: cut.getGroups()) {
			if (groups.length() > 0) groups.append(" ");
			for (int i = group.getMinIndex(); i <= group.getMaxIndex(); i++)
				groups.append((char)('a'+i));
		}
		return groups.toString();
	}

	@Test
	public void cutsAtAHeight() throws Exception {
		TreeCut cut = cut(TREE);
		assertEquals("", groups(cut));
		cut.setHeight(0.2);
		assertEquals("abcd e", groups(cut));
		cut.setHeight(0.5);
		assertEquals("ab cd e", groups(cut));
		cut.setHeight(0.92);
		assertEquals("ab c d e", groups(cut));
		cut.setHeight(5);
		assertEquals("a b c d e", groups(cut));
		cut.setHeight(-5);
		assertEquals("abcd e", groups(cut));
		cut.clear();
		assertEquals("", groups(cut));
		assertNull(cut.getHeight());
	}

	@Test
	public void cutsIntoANumberOfGroups() throws Exception {
		TreeCut cut = cut(TREE);
		for (int count = 2; count <= 5; count++) {
			cut.setGroupCount(count);
			assertEquals(count, cut.getGroups().size());
		}
		cut.setGroupCount(1);
		assertNull(cut.getHeight());
	}

	@Test
	public void skipsImpossibleNumbersOfGroups() throws Exception {
		// The middle two merges are tied, so there can't be 3 groups
		TreeCut cut = cut("GROUP1X\ta\tb\t0.5", "GROUP2X\tc\td\t0.5", "GROUP3X\tGROUP1X\tGROUP2X\t0.1");
		cut.setGroupCount(2);
		cut.setGroupCount(3);
		assertEquals(4, cut.getGroups().size());
		cut.setGroupCount(3);
		assertEquals(2, cut.getGroups().size());
	}

	@Test
	public void automaticCutFindsTheClusters() throws Exception {
		TreeCut cut = cut(TREE);
		cut.setAutomatic();
		assertEquals("ab cd e", groups(cut));
	}

	@Test
	public void handlesMergesCloserToTheRootThanTheirParent() throws Exception {
		TreeCut cut = cut("GROUP1X\ta\tb\t0.9", "GROUP2X\tGROUP1X\tc\t0.2", "GROUP3X\tGROUP2X\td\t0.4");
		for (int count = 2; count <= 4; count++) {
			cut.setGroupCount(count);
			// There is no height that splits GROUP3X but not GROUP2X
			assertEquals(count == 2 ? 3 : count, cut.getGroups().size());
			cut.clear();
		}
	}

	@Test
	public void cannotCutIdenticalRows() throws Exception {
		TreeCut cut = cut("GROUP1X\ta\tb\t1.0", "GROUP2X\tGROUP1X\tc\t1.0");
		assertFalse(cut.canCut());
		cut.setAutomatic();
		cut.setGroupCount(2);
		cut.setHeight(0.5);
		assertEquals("", groups(cut));
	}

	@Test
	public void cutsLargeDistances() throws Exception {
		TreeCut cut = cut("GROUP1X\ta\tb\t-3.0", "GROUP2X\tGROUP1X\tc\t-20.0", "GROUP3X\tGROUP2X\td\t-50.0");
		cut.setGroupCount(2);
		assertEquals("abc d", groups(cut));
		cut.setGroupCount(3);
		assertEquals("ab c d", groups(cut));
	}

	@Test
	public void colorsTheBranches() throws Exception {
		TreeCut cut = cut(TREE);
		cut.setGroupCount(3);
		Color first = drawer.getNodeById("GROUP1X").getColor();
		assertEquals(cut.getGroups().get(0).getColor(), first);
		assertEquals(first, drawer.getNodeById("a").getColor());
		assertNotEquals(first, drawer.getNodeById("GROUP2X").getColor());
		assertEquals(Color.black, drawer.getNodeById("GROUP3X").getColor());
		cut.clear();
		assertEquals(Color.black, drawer.getNodeById("GROUP1X").getColor());
	}

	@Test
	public void labelsStayWithTheirBranch() throws Exception {
		TreeCut cut = cut(TREE);
		cut.setGroupCount(3);
		assertEquals("Group 2", cut.getGroups().get(1).getLabel());
		cut.setLabel("GROUP2X", " Kinases ");
		assertEquals("Kinases", cut.getGroups().get(1).getLabel());
		cut.setGroupCount(2);
		assertEquals("Group 1", cut.getGroups().get(0).getLabel());
		cut.setGroupCount(3);
		assertEquals("Kinases", cut.getGroups().get(1).getLabel());
		cut.setLabel("GROUP2X", "");
		assertEquals("Group 2", cut.getGroups().get(1).getLabel());
	}

	@Test
	public void savesAndRestores() throws Exception {
		TreeCut cut = cut(TREE);
		cut.setGroupCount(3);
		cut.setLabel("GROUP2X", "Kinases");

		// Left over from an earlier cut, and not in the tree
		CyNode other = network.addNode();
		network.getRow(other).set(CyNetwork.NAME, "other");
		network.getDefaultNodeTable().createColumn("Tree Group", String.class, false);
		network.getRow(other).set("Tree Group", "old");

		assertEquals(5, TreeCutPanel.saveGroups(cut, network, model.getGeneHeaderInfo(), "Tree Group"));
		List<String> labels = new ArrayList<>();
		for (CyNode node: network.getNodeList())
			labels.add(network.getRow(node).get(CyNetwork.NAME, String.class)+"="
			           +network.getRow(node).get("Tree Group", String.class));
		labels.sort(null);
		assertEquals(Arrays.asList("a=Group 1", "b=Group 1", "c=Kinases", "d=Kinases", "e=Group 3", "other=null"), labels);

		TreeCut restored = load();
		TreeCutPanel.restoreCut(restored, network);
		assertEquals(cut.getHeight(), restored.getHeight());
		assertEquals("ab cd e", groups(restored));
		assertEquals("Kinases", restored.getGroups().get(1).getLabel());
		assertTrue(restored.getLabels().containsKey("GROUP2X"));
	}
}
