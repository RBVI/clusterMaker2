package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hdbscan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.NetworkTestSupport;
import org.cytoscape.work.TaskMonitor;
import org.cytoscape.work.json.JSONResult;
import org.cytoscape.work.util.ListSingleSelection;
import org.junit.Before;
import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.ui.KnnView;

public class HDBSCANTest {
	// A group of four nodes, a group of three, one that isn't near either, and one without any data
	private static final double[][] DATA = 
		{{0, 0}, {10, 10}, {0, 1}, {10, 11.1}, {1, 0.2}, {11, 10.2}, {1.1, 1.3}, {40, -30}, null};

	private CyNetwork network;
	private List<CyNode> nodes;
	private ClusterManager manager;
	private TaskMonitor monitor;
	private HDBSCANContext context;

	@Before
	public void setUp() {
		network = new NetworkTestSupport().getNetwork();
		network.getDefaultNodeTable().createColumn("x", Double.class, false);
		network.getDefaultNodeTable().createColumn("y", Double.class, false);
		nodes = new ArrayList<>();
		for (int i = 0; i < DATA.length; i++) {
			CyNode node = network.addNode();
			nodes.add(node);
			network.getRow(node).set(CyNetwork.NAME, "n"+i);
			if (DATA[i] != null) {
				network.getRow(node).set("x", DATA[i][0]);
				network.getRow(node).set("y", DATA[i][1]);
			}
		}
		manager = mock(ClusterManager.class);
		when(manager.getNetwork()).thenReturn(network);
		monitor = mock(TaskMonitor.class);
		context = new HDBSCANContext();
		context.setNetwork(network);
		context.minClusterSize = 3;
		context.minSamples = 2;
		context.attributeList.nodeAttributeList.setSelectedValues(Arrays.asList("x", "y"));
	}

	private HDBSCAN run() {
		HDBSCAN task = new HDBSCAN(context, manager);
		task.run(monitor);
		return task;
	}

	private void checkClusters(Integer... expected) {
		for (int i = 0; i < expected.length; i++) {
			assertEquals("n"+i, expected[i], network.getRow(nodes.get(i)).get(HDBSCAN.CLUSTER_COLUMN, Integer.class));
			Double probability = network.getRow(nodes.get(i)).get(HDBSCAN.PROBABILITY_COLUMN, Double.class);
			if (expected[i] == null)
				assertNull("n"+i, probability);
			else
				assertTrue("n"+i, probability > 0 && probability <= 1);
		}
	}

	@Test
	public void savesClusters() {
		HDBSCAN task = run();
		verify(monitor, never()).showMessage(eq(TaskMonitor.Level.ERROR), anyString());
		checkClusters(0, 1, 0, 1, 0, 1, 0, null, null);

		List<String> order = Arrays.asList("n0", "n2", "n4", "n6", "n1", "n3", "n5");
		assertEquals(order, network.getRow(network).getList(ClusterManager.NODE_ORDER_ATTRIBUTE, String.class));
		assertEquals(Arrays.asList("n0\t0", "n2\t0", "n4\t0", "n6\t0", "n1\t1", "n3\t1", "n5\t1"),
		             network.getRow(network).getList(ClusterManager.CLUSTER_NODE_ATTRIBUTE, String.class));
		assertTrue(network.getRow(network).getList(ClusterManager.CLUSTER_PARAMS_ATTRIBUTE, String.class)
		           .contains("minClusterSize=3"));
		assertTrue(KnnView.isReady(network));
		assertTrue(task.getResults(JSONResult.class).getJSON().contains("\"members\": [\"n1\",\"n3\",\"n5\"]"));
		verify(manager, never()).createGroup(any(), any(), any(), any(), eq(true));
	}

	@Test
	public void oldClustersAreRemoved() {
		run();
		network.getRow(nodes.get(4)).set("x", -500.0);
		run();
		checkClusters(0, 1, 0, 1, null, 1, 0, null, null);

		// None of them are near enough to each other now
		context.minClusterSize = 5;
		HDBSCAN task = run();
		verify(monitor).showMessage(eq(TaskMonitor.Level.WARN), anyString());
		assertNull(network.getDefaultNodeTable().getColumn(HDBSCAN.CLUSTER_COLUMN));
		assertNull(network.getDefaultNodeTable().getColumn(HDBSCAN.PROBABILITY_COLUMN));
		assertFalse(KnnView.isReady(network));
		assertEquals("{}", task.getResults(JSONResult.class).getJSON());
	}

	@Test
	public void selectedNodesAndGroups() {
		for (int i = 0; i < 7; i++)
			if (i != 6) network.getRow(nodes.get(i)).set(CyNetwork.SELECTED, true);
		context.selectedOnly = true;
		context.createGroups = true;
		run();
		checkClusters(0, 1, 0, 1, 0, 1, null, null, null);
		verify(manager).createGroup(network, "Cluster_0", Arrays.asList(nodes.get(0), nodes.get(2), nodes.get(4)), null, true);
	}

	@Test
	public void invalidSettings() {
		context.minClusterSize = 1;
		checkRejected();
	}

	// This is how commands set the metric if they don't recognize the name
	@Test
	@SuppressWarnings({"unchecked", "rawtypes"})
	public void unknownMetric() throws Exception {
		Field selected = ListSingleSelection.class.getDeclaredField("selected");
		selected.setAccessible(true);
		selected.set(context.metric, "Manhattan");
		assertThrows(IllegalArgumentException.class, this::run);
	}

	@Test
	public void settingsAreNotShared() {
		HDBSCANTaskFactory factory = new HDBSCANTaskFactory(manager);
		HDBSCAN first = (HDBSCAN)factory.createTaskIterator().next();
		first.context.minClusterSize = 50;
		assertEquals(5, ((HDBSCAN)factory.createTaskIterator().next()).context.minClusterSize);
	}

	@Test
	public void tooFewNodes() {
		context.minSamples = 9;
		checkRejected();
	}

	@Test
	public void noColumns() {
		context.attributeList.nodeAttributeList.setSelectedValues(Collections.emptyList());
		checkRejected();
	}

	private void checkRejected() {
		run();
		verify(monitor).showMessage(eq(TaskMonitor.Level.ERROR), anyString());
		assertNull(network.getDefaultNodeTable().getColumn(HDBSCAN.CLUSTER_COLUMN));
	}
}
