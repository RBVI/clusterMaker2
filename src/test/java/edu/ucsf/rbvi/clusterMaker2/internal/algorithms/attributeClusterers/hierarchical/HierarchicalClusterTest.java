package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hierarchical;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import org.cytoscape.model.CyEdge;
import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.NetworkTestSupport;
import org.cytoscape.work.TaskMonitor;
import org.cytoscape.work.util.ListSingleSelection;
import org.junit.Before;
import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.api.DistanceMetric;

public class HierarchicalClusterTest {
	private static final double[][] DATA = {{0, 0.1}, {1.2, 0.3}, {5, 5.4}, {5.9, 5}, {10, 0.7}, {10.4, 2.1}, {3, 8.8}};

	private CyNetwork network;
	private ClusterManager manager;
	private TaskMonitor monitor;

	@Before
	public void setUp() {
		network = new NetworkTestSupport().getNetwork();
		network.getDefaultNodeTable().createColumn("x", Double.class, false);
		network.getDefaultNodeTable().createColumn("y", Double.class, false);
		network.getDefaultEdgeTable().createColumn("weight", Double.class, false);
		CyNode previous = null;
		for (int i = 0; i < DATA.length; i++) {
			CyNode node = network.addNode();
			network.getRow(node).set(CyNetwork.NAME, "n"+i);
			network.getRow(node).set("x", DATA[i][0]);
			network.getRow(node).set("y", DATA[i][1]);
			if (previous != null)
				network.getRow(network.addEdge(previous, node, false)).set("weight", 0.5);
			previous = node;
		}
		manager = mock(ClusterManager.class);
		when(manager.getNetwork()).thenReturn(network);
		monitor = mock(TaskMonitor.class);
	}

	private HierarchicalContext context(ClusterMethod linkage) {
		HierarchicalContext context = new HierarchicalContext();
		context.setNetwork(network);
		context.linkage.setSelectedValue(linkage);
		context.clusterAttributes = false;
		return context;
	}

	// The expected heights are from scipy.cluster.hierarchy.linkage
	private void checkHeights(ClusterMethod linkage, double... expected) {
		HierarchicalContext context = context(linkage);
		context.attributeList.nodeAttributeList.setSelectedValues(Arrays.asList("x", "y"));
		new HierarchicalCluster(context, manager).run(monitor);

		List<String> tree = network.getRow(network).getList(ClusterManager.CLUSTER_NODE_ATTRIBUTE, String.class);
		double[] heights = new double[tree.size()];
		for (int i = 0; i < heights.length; i++)
			heights[i] = 1.0-Double.parseDouble(tree.get(i).split("\t")[3]);

		// Euclidean distances are scaled so that the largest is 1
		double max = expected[expected.length-1];
		for (int i = 0; i < expected.length; i++)
			expected[i] /= max;
		assertArrayEquals(linkage.toString(), expected, heights, 1e-8);
		assertTrue(network.getRow(network).getList(ClusterManager.CLUSTER_PARAMS_ATTRIBUTE, String.class)
		           .contains("linkage="+linkage));
	}

	@Test
	public void averageLinkage() {
		checkHeights(ClusterMethod.AVERAGE_LINKAGE,
		             0.6964194139, 0.8602325267, 1.0295630141, 3.0846769462, 5.3237712259, 5.9853636016);
	}

	@Test
	public void singleLinkage() {
		checkHeights(ClusterMethod.SINGLE_LINKAGE,
		             0.6964194139, 0.8602325267, 1.0295630141, 2.7892651362, 3.7854986461, 4.4972213644);
	}

	@Test
	public void maximumLinkage() {
		checkHeights(ClusterMethod.MAXIMUM_LINKAGE,
		             0.6964194139, 0.8602325267, 1.0295630141, 3.3800887562, 6.507303589, 7.570006605);
	}

	@Test
	public void centroidLinkage() {
		checkHeights(ClusterMethod.CENTROID_LINKAGE,
		             0.6964194139, 0.8602325267, 1.0295630141, 3.0791638475, 5.2300945392, 5.3806505183);
	}

	@Test
	public void wardLinkage() {
		checkHeights(ClusterMethod.WARD_LINKAGE,
		             0.6964194139, 0.8602325267, 1.0295630141, 3.5555121525, 8.1024276198, 9.0949593575);
	}

	@Test
	public void wardLinkageNeedsEuclideanDistances() {
		HierarchicalContext context = context(ClusterMethod.WARD_LINKAGE);
		context.attributeList.nodeAttributeList.setSelectedValues(Arrays.asList("x", "y"));
		context.metric.setSelectedValue(DistanceMetric.CITYBLOCK);
		checkRejected(context);
	}

	// This is how commands set the linkage if they don't recognize the name
	@Test
	public void unknownLinkage() throws Exception {
		HierarchicalContext context = context(ClusterMethod.AVERAGE_LINKAGE);
		context.attributeList.nodeAttributeList.setSelectedValues(Arrays.asList("x", "y"));
		Field selected = ListSingleSelection.class.getDeclaredField("selected");
		selected.setAccessible(true);
		selected.set(context.linkage, "Ward");
		assertThrows(IllegalArgumentException.class, () -> new HierarchicalCluster(context, manager).run(monitor));
	}

	@Test
	public void centroidLinkageNeedsNodeColumns() {
		checkRejected(edgeContext(ClusterMethod.CENTROID_LINKAGE));
	}

	@Test
	public void wardLinkageNeedsNodeColumns() {
		checkRejected(edgeContext(ClusterMethod.WARD_LINKAGE));
	}

	// The nodes form a chain, so most pairs don't have an edge
	@Test
	public void missingEdgesAreUncorrelated() {
		for (ClusterMethod linkage: new ClusterMethod[] {ClusterMethod.AVERAGE_LINKAGE, ClusterMethod.MAXIMUM_LINKAGE}) {
			double[] weights = {0.9, 0.1, 0.8, 0.1, 0.7, 0.1};
			for (CyEdge edge: network.getEdgeList()) {
				int source = Integer.parseInt(network.getRow(edge.getSource()).get(CyNetwork.NAME, String.class).substring(1));
				network.getRow(edge).set("weight", weights[source]);
			}
			new HierarchicalCluster(edgeContext(linkage), manager).run(monitor);

			List<String> tree = network.getRow(network).getList(ClusterManager.CLUSTER_NODE_ATTRIBUTE, String.class);
			String[][] pairs = {{"n0", "n1"}, {"n2", "n3"}, {"n4", "n5"}};
			for (int i = 0; i < pairs.length; i++) {
				String[] merge = tree.get(i).split("\t");
				assertEquals(new HashSet<>(Arrays.asList(pairs[i])), new HashSet<>(Arrays.asList(merge[1], merge[2])));
			}
			for (String merge: tree)
				assertFalse(merge, merge.contains("NaN"));
		}
	}

	private HierarchicalContext edgeContext(ClusterMethod linkage) {
		HierarchicalContext context = context(linkage);
		context.attributeList.nodeAttributeList.setSelectedValues(Collections.emptyList());
		context.attributeList.edgeAttributeList.setSelectedValue("weight");
		return context;
	}

	private void checkRejected(HierarchicalContext context) {
		new HierarchicalCluster(context, manager).run(monitor);
		verify(monitor).showMessage(eq(TaskMonitor.Level.ERROR), anyString());
		assertNull(network.getDefaultNetworkTable().getColumn(ClusterManager.CLUSTER_NODE_ATTRIBUTE));
	}
}
