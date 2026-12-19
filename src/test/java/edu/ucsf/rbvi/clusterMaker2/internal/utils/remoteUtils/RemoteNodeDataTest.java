package edu.ucsf.rbvi.clusterMaker2.internal.utils.remoteUtils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.NetworkTestSupport;
import org.cytoscape.work.TaskMonitor;
import org.junit.Before;
import org.junit.Test;

public class RemoteNodeDataTest {
	private static final List<String> COLUMNS = Arrays.asList("name", "x", "count");

	private CyNetwork network;
	private TaskMonitor monitor;

	@Before
	public void setUp() {
		network = new NetworkTestSupport().getNetwork();
		network.getDefaultNodeTable().createColumn("x", Double.class, false);
		network.getDefaultNodeTable().createColumn("count", Integer.class, false);
		monitor = mock(TaskMonitor.class);
	}

	private CyNode node(String name, Double x, Integer count) {
		CyNode node = network.addNode();
		network.getRow(node).set(CyNetwork.NAME, name);
		network.getRow(node).set("x", x);
		network.getRow(node).set("count", count);
		return node;
	}

	private List<List<String>> rows(boolean selectedOnly) {
		return RemoteNodeData.getRows(network, COLUMNS, selectedOnly, "umap", monitor);
	}

	@Test
	public void leavesOutNodesWithMissingValues() {
		node("a", 1.5, 0);
		node("b", null, 2);
		node("c", Double.NaN, 3);
		node("d", 0.0, 4);

		// The order of the nodes isn't defined
		assertEquals(new HashSet<>(Arrays.asList(Arrays.asList("a", "1.5", "0"), Arrays.asList("d", "0.0", "4"))),
		             new HashSet<>(rows(false)));
		verify(monitor).showMessage(eq(TaskMonitor.Level.WARN), contains("2 nodes"));
	}

	@Test
	public void clearsOldResultsForNodesLeftOut() {
		network.getDefaultNodeTable().createColumn("umap_x", Double.class, false);
		network.getDefaultNodeTable().createColumn("umap_y", Double.class, false);
		CyNode complete = node("a", 1.5, 1);
		CyNode missing = node("b", null, 2);
		network.getRow(complete).set("umap_x", 7.0);
		network.getRow(missing).set("umap_x", 7.0);

		rows(false);
		assertEquals(Double.valueOf(7.0), network.getRow(complete).get("umap_x", Double.class));
		assertNull(network.getRow(missing).get("umap_x", Double.class));
	}

	@Test
	public void usesOnlySelectedNodes() {
		CyNode selected = node("a", 1.5, 1);
		node("b", null, 2);
		network.getRow(selected).set(CyNetwork.SELECTED, true);

		assertEquals(Arrays.asList(Arrays.asList("a", "1.5", "1")), rows(true));
		verify(monitor, never()).showMessage(any(), anyString());
	}
}
