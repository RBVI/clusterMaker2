package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.ranking;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.cytoscape.model.CyEdge;
import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.NetworkTestSupport;
import org.cytoscape.work.TaskMonitor;
import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.ranking.PR.PR;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.ranking.PR.PRContext;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.ranking.PRWP.PRWP;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.ranking.PRWP.PRWPContext;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;

/**
 * Each node is a cluster of its own, so that the ranks are the scores of the nodes, scaled to 0-1.
 * The expected values are from networkx.pagerank with alpha=0.9, scaled in the same way.
 */
public class PageRankTest {
	private static final int[][] EDGES = {{0, 1}, {0, 2}, {1, 2}, {3, 2}, {3, 0}, {2, 4}};
	private static final double[] WEIGHTS = {1, 2, 1, 3, 1, 1};
	// Node 3 only has edges with a weight of 0
	private static final double[] ZERO_WEIGHTS = {1, 2, 1, 0, 0, 1};
	private static final double[] PRIORS = {0.5, 0.1, 0.2, 0.9, 0.3};

	private final TaskMonitor monitor = mock(TaskMonitor.class);
	private final ClusterManager manager = mock(ClusterManager.class);

	private CyNetwork network(boolean directed, double[] weights) {
		CyNetwork network = new NetworkTestSupport().getNetwork();
		network.getDefaultNetworkTable().createColumn(ClusterManager.CLUSTER_ATTRIBUTE, String.class, false);
		network.getRow(network).set(ClusterManager.CLUSTER_ATTRIBUTE, "cluster");
		network.getDefaultNodeTable().createColumn("cluster", Integer.class, false);
		network.getDefaultNodeTable().createColumn("prior", Double.class, false);
		network.getDefaultEdgeTable().createColumn("weight", Double.class, false);

		List<CyNode> nodes = new ArrayList<>();
		for (int i = 0; i < PRIORS.length; i++) {
			CyNode node = network.addNode();
			network.getRow(node).set("cluster", i+1);
			network.getRow(node).set("prior", PRIORS[i]);
			nodes.add(node);
		}
		for (int i = 0; i < EDGES.length; i++) {
			CyEdge edge = network.addEdge(nodes.get(EDGES[i][0]), nodes.get(EDGES[i][1]), directed);
			network.getRow(edge).set("weight", weights[i]);
		}
		when(manager.getNetwork()).thenReturn(network);
		return network;
	}

	private void assertScores(CyNetwork network, String column, double... expected) {
		for (CyNode node: network.getNodeList()) {
			int cluster = network.getRow(node).get("cluster", Integer.class);
			assertEquals("node " + (cluster-1), expected[cluster-1], network.getRow(node).get(column, Double.class), 1e-5);
		}
	}

	private void assertPageRank(CyNetwork network, boolean weighted, double... expected) {
		PRContext context = new PRContext(manager);
		PR task = new PR(context, manager);
		context.normalizationContext.normalization.setSelectedValue("None");
		if (weighted)
			context.edgeAttributes.setSelectedValues(Collections.singletonList("weight"));
		task.run(monitor);
		assertScores(network, PR.SHORTNAME, expected);
	}

	private void assertPageRankWithPriors(CyNetwork network, boolean weighted, double... expected) {
		PRWPContext context = new PRWPContext(manager);
		PRWP task = new PRWP(context, manager);
		context.normalizationContext.normalization.setSelectedValue("None");
		context.nodeAttributes.setSelectedValues(Collections.singletonList("prior"));
		if (weighted)
			context.edgeAttributes.setSelectedValues(Collections.singletonList("weight"));
		task.run(monitor);
		assertScores(network, PRWP.SHORTNAME, expected);
	}

	@Test
	public void testDirected() {
		assertPageRank(network(true, WEIGHTS), true, 0.068667, 0.112156, 0.805924, 0.000000, 1.000000);
	}

	@Test
	public void testDirectedWithoutWeights() {
		assertPageRank(network(true, WEIGHTS), false, 0.139285, 0.201964, 0.801588, 0.000000, 1.000000);
	}

	@Test
	public void testUndirected() {
		assertPageRank(network(false, WEIGHTS), true, 0.484492, 0.158856, 1.000000, 0.472965, 0.000000);
	}

	@Test
	public void testUndirectedWithoutWeights() {
		assertPageRank(network(false, WEIGHTS), false, 0.641921, 0.312731, 1.000000, 0.312731, 0.000000);
	}

	@Test
	public void testZeroWeights() {
		assertPageRank(network(true, ZERO_WEIGHTS), true, 0.138447, 0.133832, 0.803452, 0.000000, 1.000000);
	}

	@Test
	public void testPriors() {
		assertPageRankWithPriors(network(true, WEIGHTS), true, 0.290819, 0.000000, 0.889290, 0.437435, 1.000000);
	}

	@Test
	public void testPriorsWithoutWeights() {
		assertPageRankWithPriors(network(true, WEIGHTS), false, 0.356839, 0.000000, 0.862627, 0.352354, 1.000000);
	}

	@Test
	public void testPriorsWithZeroWeights() {
		assertPageRankWithPriors(network(true, ZERO_WEIGHTS), true, 0.422536, 0.000000, 0.879801, 0.418576, 1.000000);
	}
}
