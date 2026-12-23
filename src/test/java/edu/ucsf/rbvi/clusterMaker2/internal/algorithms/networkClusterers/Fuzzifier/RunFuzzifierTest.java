package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.Fuzzifier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.NetworkTestSupport;
import org.cytoscape.work.TaskMonitor;
import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.FuzzyNodeCluster;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.NodeCluster;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;

public class RunFuzzifierTest {
	private final CyNetwork network = new NetworkTestSupport().getNetwork();
	private final TaskMonitor monitor = mock(TaskMonitor.class);

	private List<CyNode> nodes(int n) {
		List<CyNode> nodes = new ArrayList<>();
		for (int i = 0; i < n; i++)
			nodes.add(network.addNode());
		return nodes;
	}

	private CyMatrix matrix(List<CyNode> nodes, double[][] values, boolean sparse) {
		CyMatrix matrix = sparse ? CyMatrixFactory.makeSparseMatrix(network, values.length, values.length)
		                         : CyMatrixFactory.makeLargeMatrix(network, values.length, values.length);
		matrix.setRowNodes(nodes);
		matrix.setColumnNodes(nodes);
		for (int row = 0; row < values.length; row++)
			for (int col = 0; col < values.length; col++)
				if (values[row][col] != 0.0)
					matrix.setValue(row, col, values[row][col]);
		return matrix;
	}

	// Edges mostly within blocks of 6 nodes, with weights; symmetric unless directed
	private static double[][] values(int n, int edges, boolean directed, long seed) {
		Random random = new Random(seed);
		double[][] values = new double[n][n];
		for (int e = 0; e < edges; e++) {
			int a = random.nextInt(n);
			int b = random.nextDouble() < 0.8 ? Math.min(n-1, (a/6)*6 + random.nextInt(6)) : random.nextInt(n);
			if (a == b) continue;
			double w = 0.1 + random.nextDouble();
			values[b][a] = w;
			if (!directed) values[a][b] = w;
		}
		return values;
	}

	// Clusters are the blocks of 6, numbered with gaps, in a shuffled member order
	private static List<NodeCluster> clusters(List<CyNode> nodes, long seed) {
		NodeCluster.reset();
		Random random = new Random(seed);
		List<NodeCluster> clusters = new ArrayList<>();
		for (int start = 0; start < nodes.size(); start += 6) {
			List<CyNode> members = new ArrayList<>(nodes.subList(start, Math.min(nodes.size(), start+6)));
			java.util.Collections.shuffle(members, random);
			clusters.add(new NodeCluster(start/2 + 1, members));
		}
		return clusters;
	}

	private String run(List<NodeCluster> clusters, CyMatrix matrix, double threshold) {
		FuzzifierContext context = new FuzzifierContext();
		FuzzyNodeCluster.reset();
		RunFuzzifier fuzzifier = new RunFuzzifier(clusters, matrix, clusters.size(), threshold, 0, monitor);
		return describe(fuzzifier.run(network, context, monitor), matrix.getRowNodes());
	}

	private static String describe(List<FuzzyNodeCluster> clusters, List<CyNode> nodes) {
		StringBuilder result = new StringBuilder();
		for (FuzzyNodeCluster cluster: clusters) {
			result.append(cluster.getClusterNumber()).append(":");
			for (CyNode node: cluster)
				result.append(" ").append(nodes.indexOf(node)).append("=").append(cluster.getMembership(node));
			result.append("\n");
		}
		return result.toString();
	}

	/**
	 * The algorithm as it was before it only read the edges: every node against every member of
	 * every cluster, in the same order.  Members that aren't in the matrix are left out.
	 */
	private static String reference(List<NodeCluster> clusters, List<CyNode> nodes, double[][] d, double threshold) {
		int n = d.length;
		int maxCluster = NodeCluster.getMaxClusterNumber();
		double[][] memberships = new double[n][maxCluster];
		for (double[] row: memberships) Arrays.fill(row, Double.NaN);
		int[] base = new int[n];
		Arrays.fill(base, -1);
		for (NodeCluster cluster: clusters) {
			int group = cluster.getClusterNumber()-1;
			List<Integer> idx = new ArrayList<>();
			for (CyNode node: cluster)
				if (nodes.indexOf(node) >= 0) idx.add(nodes.indexOf(node));
			for (int i: idx) base[i] = group;
			double sum1 = 0.0;
			for (int i = 0; i < idx.size(); i++)
				for (int j = i+1; j < idx.size(); j++)
					sum1 += Math.pow(d[idx.get(i)][idx.get(j)], 2);
			if (sum1 == 0.0) continue;
			int n1 = idx.size();
			for (int node = 0; node < n; node++) {
				double sum12 = 0.0;
				for (int c: idx) sum12 += Math.pow(d[node][c], 2);
				double result = sum12/n1 - sum1/Math.pow(n1, 2);
				if (result > 0.0) memberships[node][group] = Math.sqrt(result);
			}
		}
		for (double[] row: memberships) {
			double sum = 0.0;
			for (double v: row) if (!Double.isNaN(v)) sum += v;
			for (int g = 0; g < row.length; g++) if (!Double.isNaN(row[g])) row[g] = sum == 0.0 ? 1.0 : row[g]/sum;
		}
		StringBuilder result = new StringBuilder();
		for (int g = 0; g < maxCluster; g++) {
			StringBuilder line = new StringBuilder();
			int size = 0;
			for (int node = 0; node < n; node++) {
				double v = memberships[node][g];
				if (!Double.isNaN(v) && (v > threshold || base[node] == g)) {
					line.append(" ").append(node).append("=").append(v);
					size++;
				}
			}
			if (size >= 1) result.append(g+1).append(":").append(line).append("\n");
		}
		return result.toString();
	}

	private void check(int n, boolean directed, long seed, double threshold) {
		List<CyNode> nodes = nodes(n);
		double[][] d = values(n, n*3, directed, seed);
		List<NodeCluster> clusters = clusters(nodes, seed);
		String expected = reference(clusters, nodes, d, threshold);
		assertTrue(expected.length() > 0);
		assertEquals(expected, run(clusters, matrix(nodes, d, true), threshold));
		assertEquals(expected, run(clusters, matrix(nodes, d, false), threshold));
	}

	@Test
	public void matchesTheFullCalculation() {
		for (long seed = 1; seed <= 5; seed++)
			check(97, false, seed, 0.2);
	}

	@Test
	public void matchesTheFullCalculationForDirectedEdges() {
		for (long seed = 1; seed <= 5; seed++)
			check(61, true, seed, 0.1);
	}

	@Test
	public void keepsBaseMembersBelowTheThreshold() {
		check(40, false, 7, 0.99);
	}

	@Test
	public void ignoresMembersThatAreNotInTheMatrix() {
		// As with "selected only": the matrix has only some of the nodes
		List<CyNode> all = nodes(60);
		List<CyNode> inMatrix = new ArrayList<>();
		for (int i = 0; i < all.size(); i++) if (i % 5 != 0) inMatrix.add(all.get(i));
		double[][] d = values(inMatrix.size(), inMatrix.size()*3, false, 3);
		List<NodeCluster> clusters = clusters(all, 3);
		String expected = reference(clusters, inMatrix, d, 0.2);
		assertEquals(expected, run(clusters, matrix(inMatrix, d, true), 0.2));
	}
}
