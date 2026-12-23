package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.MCL;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.cytoscape.model.CyEdge;
import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.NetworkTestSupport;
import org.cytoscape.work.TaskMonitor;
import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.NodeCluster;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.edgeConverters.NoneConverter;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;

public class RunMCLTest {
	private static final double THRESHOLD = 1e-15;

	private final CyNetwork network = new NetworkTestSupport().getNetwork();
	private final TaskMonitor monitor = mock(TaskMonitor.class);

	private CyMatrix matrix(double[][] values) {
		List<CyNode> nodes = new ArrayList<>();
		for (int i = 0; i < values.length; i++)
			nodes.add(network.addNode());
		CyMatrix matrix = CyMatrixFactory.makeLargeMatrix(network, values.length, values.length);
		matrix.setRowNodes(nodes);
		matrix.setColumnNodes(nodes);
		for (int row = 0; row < values.length; row++)
			for (int col = 0; col < values.length; col++)
				matrix.setValue(row, col, values[row][col]);
		return matrix;
	}

	private static double[][] withLoops(int size, int[]... edges) {
		double[][] values = new double[size][size];
		for (int[] edge: edges) {
			values[edge[0]][edge[1]] = values[edge[1]][edge[0]] = 1;
			values[edge[0]][edge[0]] = values[edge[1]][edge[1]] = 1;
		}
		return values;
	}

	private RunMCL mcl(CyMatrix matrix, int threads) {
		return new RunMCL(matrix, 2.5, 16, THRESHOLD, 0.001, threads, true, monitor);
	}

	private String clusters(CyMatrix matrix, int threads) {
		StringBuilder result = new StringBuilder();
		for (NodeCluster cluster: mcl(matrix, threads).run(network, monitor)) {
			result.append(cluster.getClusterNumber()).append(":");
			for (CyNode node: cluster)
				result.append(" ").append(matrix.getRowNodes().indexOf(node));
			result.append("; ");
		}
		return result.toString();
	}

	// A triangle and a 4-clique with one edge between them, a pair, and a node with no edges
	private static double[][] example() {
		return withLoops(10, new int[][] {{0, 1}, {0, 2}, {1, 2}, {2, 3}, 
		                 {3, 4}, {3, 5}, {3, 6}, {4, 5}, {4, 6}, {5, 6}, {7, 9}});
	}

	@Test
	public void findsClusters() {
		assertEquals("1: 3 4 5 6; 2: 0 1 2; 3: 7 9; ", clusters(matrix(example()), 0));
	}

	@Test
	public void threadsDoNotChangeTheResult() {
		assertEquals(clusters(matrix(example()), 1), clusters(matrix(example()), 4));
	}

	@Test
	public void ignoresMissingValues() {
		double[][] values = example();
		values[0][8] = values[8][0] = Double.NaN;
		assertEquals("1: 3 4 5 6; 2: 0 1 2; 3: 7 9; ", clusters(matrix(values), 0));
	}

	@Test
	public void returnsNullWithoutClusters() {
		assertNull(mcl(matrix(new double[3][3]), 0).run(network, monitor));
	}

	@Test
	public void returnsNullWhenCanceled() {
		RunMCL mcl = mcl(matrix(example()), 0);
		doAnswer(call -> { mcl.cancel(); return null; }).when(monitor).setStatusMessage(anyString());
		assertNull(mcl.run(network, monitor));
	}

	// The sparse matrix that MCLCluster uses gives exactly the same clusters as a dense one
	@Test
	public void sparseMatrixMatchesDenseMatrix() {
		int size = 300;
		Random random = new Random(2);
		network.getDefaultEdgeTable().createColumn("weight", Double.class, false);
		List<CyNode> nodes = new ArrayList<>();
		for (int i = 0; i < size; i++)
			nodes.add(network.addNode());
		for (int i = 0; i < 4*size; i++) {
			// Mostly within groups of 10, and some nodes don't have any edges
			int a = random.nextInt(size - 10);
			int b = random.nextInt(4) > 0 ? a/10*10 + random.nextInt(10) : random.nextInt(size - 10);
			CyEdge edge = network.addEdge(nodes.get(a), nodes.get(b), false);
			network.getRow(edge).set("weight", 0.1 + random.nextDouble());
		}
		String expected = null;
		for (boolean sparse: new boolean[] {false, true}) {
			CyMatrix matrix = CyMatrixFactory.makeLargeMatrix(network, "weight", false, new NoneConverter(),
			                                                  true, Double.MIN_VALUE, sparse);
			matrix.adjustDiagonals();
			String result = clusters(matrix, 0);
			if (expected == null) expected = result;
			else assertEquals(expected, result);
		}
	}

	// Follow the definition of MCL step by step, using dense matrices
	@Test
	public void matchesTheDefinition() {
		int size = 40;
		Random random = new Random(1);
		double[][] expected = new double[size][size];
		for (int row = 0; row < size; row++) {
			for (int col = 0; col < row; col++)
				if (random.nextInt(8) == 0)
					expected[row][col] = expected[col][row] = random.nextDouble();
			expected[row][row] = 1;
		}
		MCLMatrix actual = MCLMatrix.create(matrix(expected));
		normalize(expected);

		for (int iteration = 0; iteration < 8; iteration++) {
			double[][] product = new double[size][size];
			for (int row = 0; row < size; row++)
				for (int col = 0; col < size; col++)
					for (int k = 0; k < size; k++)
						product[row][col] += expected[row][k]*expected[k][col];
			normalize(product);
			for (double[] row: product)
				for (int col = 0; col < size; col++) {
					row[col] = Math.pow(row[col], 2.5);
					if (row[col] <= THRESHOLD) row[col] = 0;
				}
			normalize(product);
			expected = product;
			actual = actual.iterate(2.5, THRESHOLD, () -> false);

			double residual = 0;
			for (int col = 0; col < size; col++) {
				double sumSquares = 0;
				for (int row = 0; row < size; row++) {
					assertEquals(expected[row][col], actual.getValue(row, col), 1e-10);
					sumSquares += expected[row][col]*expected[row][col];
				}
				residual = Math.max(residual, 1 - sumSquares);
			}
			assertEquals(residual, actual.getResidual(), 1e-10);
		}
	}

	private static void normalize(double[][] values) {
		for (int col = 0; col < values.length; col++) {
			double sum = 0;
			for (double[] row: values) sum += row[col];
			for (double[] row: values) row[col] /= sum;
		}
	}
}
