package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.SpectralBicluster;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.*;

import org.cytoscape.model.*;
import org.cytoscape.work.TaskMonitor;
import org.junit.Test;

import cern.colt.matrix.tdouble.algo.decomposition.DenseDoubleSingularValueDecomposition;
import cern.colt.matrix.tdouble.impl.DenseDoubleMatrix2D;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;

public class SpectralBiclusterTest {
	private final TaskMonitor monitor = mock(TaskMonitor.class);

	private static String[] network(CyNetwork network, double[][] values) {
		int m = values[0].length;
		String[] attrs = new String[m];
		for (int j = 0; j < m; j++) {
			network.getDefaultNodeTable().createColumn(String.format("c%02d", j), Double.class, false);
			attrs[j] = String.format("node.c%02d", j);
		}
		for (int i = 0; i < values.length; i++) {
			CyNode node = network.addNode();
			network.getRow(node).set(CyNetwork.NAME, String.format("n%03d", i));
			for (int j = 0; j < m; j++)
				if (!Double.isNaN(values[i][j]))
					network.getRow(node).set(String.format("c%02d", j), values[i][j]);
		}
		return attrs;
	}

	/** A checkerboard: row group r and column group c have their own level, plus noise, with rows and columns shuffled */
	static double[][] checkerboard(int n, int m, int r, int c, double noise, long seed, int[] rowGroup, int[] colGroup) {
		Random random = new Random(seed);
		double[][] level = new double[r][c];
		for (double[] row: level)
			for (int j = 0; j < c; j++) row[j] = 10 + random.nextDouble()*90;
		for (int i = 0; i < n; i++) rowGroup[i] = i % r;
		for (int j = 0; j < m; j++) colGroup[j] = j % c;
		shuffle(rowGroup, random);
		shuffle(colGroup, random);
		double[][] values = new double[n][m];
		for (int i = 0; i < n; i++)
			for (int j = 0; j < m; j++)
				values[i][j] = level[rowGroup[i]][colGroup[j]] + random.nextGaussian()*noise;
		return values;
	}

	private static void shuffle(int[] a, Random random) {
		for (int i = a.length - 1; i > 0; i--) {
			int k = random.nextInt(i + 1);
			int t = a[i]; a[i] = a[k]; a[k] = t;
		}
	}

	/** Whether two labelings divide the items the same way, whatever the numbers */
	static boolean samePartition(int[] a, int[] b) {
		Map<Integer,Integer> ab = new HashMap<>(), ba = new HashMap<>();
		for (int i = 0; i < a.length; i++) {
			if (ab.getOrDefault(a[i], b[i]) != b[i] || ba.getOrDefault(b[i], a[i]) != a[i]) return false;
			ab.put(a[i], b[i]);
			ba.put(b[i], a[i]);
		}
		return true;
	}

	private SpectralBiclusterContext context(int r, int c, String method) {
		SpectralBiclusterContext context = new SpectralBiclusterContext();
		context.nRowClusters = r;
		context.nColClusters = c;
		context.method.setSelectedValue(method);
		return context;
	}

	// --------------------------------------------------------------------------------------
	// Pieces

	@Test
	public void bistochasticNormalizationEqualizesRowAndColumnSums() {
		Random random = new Random(3);
		double[][] data = new double[30][8];
		for (double[] row: data) for (int j = 0; j < 8; j++) row[j] = random.nextGaussian();
		double[][] x = RunSpectralBicluster.normalize(data, RunSpectralBicluster.BISTOCHASTIC);
		double[] rowSums = new double[30], colSums = new double[8];
		for (int i = 0; i < 30; i++) for (int j = 0; j < 8; j++) { rowSums[i] += x[i][j]; colSums[j] += x[i][j]; }
		// Balanced until the matrix changes by less than 1e-5, as in scikit-learn
		for (double s: rowSums) assertEquals(rowSums[0], s, 1e-4);
		for (double s: colSums) assertEquals(colSums[0], s, 1e-4);
		// The data was shifted so that its smallest value is 0
		double min = Double.POSITIVE_INFINITY;
		for (double[] row: x) for (double v: row) min = Math.min(min, v);
		assertEquals(0, min, 0);
	}

	@Test
	public void scaleAndLogNormalizationMatchTheirFormulas() {
		double[][] data = {{1, 2, 3}, {4, 0, 2}, {-1, 5, 1}};
		// scale: shift by 1 so the minimum is 0, then divide by sqrt(row sum) and sqrt(column sum)
		double[][] shifted = {{2, 3, 4}, {5, 1, 3}, {0, 6, 2}};
		double[] rows = {9, 9, 8}, cols = {7, 10, 9};
		double[][] scaled = RunSpectralBicluster.normalize(data, RunSpectralBicluster.SCALE);
		for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++)
			assertEquals(shifted[i][j]/Math.sqrt(rows[i])/Math.sqrt(cols[j]), scaled[i][j], 1e-15);
		// log: shift so the minimum is 1; then every row and column has mean 0
		double[][] log = RunSpectralBicluster.normalize(data, RunSpectralBicluster.LOG);
		for (int i = 0; i < 3; i++) {
			double rowMean = 0, colMean = 0;
			for (int j = 0; j < 3; j++) { rowMean += log[i][j]; colMean += log[j][i]; }
			assertEquals(0, rowMean, 1e-12);
			assertEquals(0, colMean, 1e-12);
		}
		assertEquals(Math.log(3) - (Math.log(3)+Math.log(4)+Math.log(5))/3 -
		             (Math.log(3)+Math.log(6)+Math.log(1))/3 +
		             (Math.log(3)+Math.log(4)+Math.log(5)+Math.log(6)+Math.log(2)+Math.log(4)+Math.log(1)+Math.log(7)+Math.log(3))/9,
		             log[0][0], 1e-12);
	}

	@Test
	public void singularVectorsMatchAFullDecomposition() {
		Random random = new Random(5);
		for (int[] shape: new int[][] {{60, 12}, {12, 60}, {40, 40}}) {
			double[][] a = new double[shape[0]][shape[1]];
			for (double[] row: a) for (int j = 0; j < row.length; j++) row[j] = random.nextGaussian();
			// Give the leading singular values clear gaps
			for (int i = 0; i < a.length; i++) for (int j = 0; j < a[i].length; j++)
				a[i][j] += 8*Math.sin(i)*Math.cos(j) + 5*Math.cos(2*i)*Math.sin(3*j) + 3*Math.sin(i*j);
			double[][][] uv = RunSpectralBicluster.singularVectors(a, 4, 1);
			DenseDoubleSingularValueDecomposition svd =
				new DenseDoubleSingularValueDecomposition(new DenseDoubleMatrix2D(a), true, true);
			double[][] u = svd.getU().toArray(), v = svd.getV().toArray();
			for (int c = 0; c < 4; c++) {
				double du = 0, dv = 0;
				for (int i = 0; i < a.length; i++) du += u[i][c]*uv[0][c][i];
				for (int j = 0; j < a[0].length; j++) dv += v[j][c]*uv[1][c][j];
				assertEquals("left "+c+" of "+Arrays.toString(shape), 1, Math.abs(du), 1e-8);
				assertEquals("right "+c+" of "+Arrays.toString(shape), 1, Math.abs(dv), 1e-8);
			}
		}
	}

	@Test
	public void kmeansFindsSeparatedGroupsAndNumbersThemByPosition() {
		Random random = new Random(9);
		double[][] points = new double[90][2];
		int[] truth = new int[90];
		double[][] centers = {{10, 0}, {-10, 5}, {0, 20}};
		for (int i = 0; i < 90; i++) {
			truth[i] = i % 3;
			points[i][0] = centers[truth[i]][0] + random.nextGaussian();
			points[i][1] = centers[truth[i]][1] + random.nextGaussian();
		}
		RunSpectralBicluster.KMeansResult result = RunSpectralBicluster.kmeans(points, 3, new Random(1));
		assertTrue(samePartition(truth, result.labels));
		// Numbered by the first coordinate of their centers: -10, 0, 10
		assertEquals(0, result.labels[1]);
		assertEquals(1, result.labels[2]);
		assertEquals(2, result.labels[0]);
	}

	// --------------------------------------------------------------------------------------
	// The whole algorithm

	@Test
	public void recoversAPlantedCheckerboardWithEveryNormalization() {
		for (String method: new String[] {RunSpectralBicluster.BISTOCHASTIC, RunSpectralBicluster.SCALE, RunSpectralBicluster.LOG}) {
			for (long seed = 1; seed <= 3; seed++) {
				int[] rowGroup = new int[120], colGroup = new int[20];
				double[][] values = checkerboard(120, 20, 3, 4, 2, seed, rowGroup, colGroup);
				CyNetwork net = new NetworkTestSupport().getNetwork();
				String[] attrs = network(net, values);
				RunSpectralBicluster run = new RunSpectralBicluster(net, attrs, monitor, context(3, 4, method));
				assertTrue(run.cluster(false) != null);
				assertTrue(method+" rows, seed "+seed, samePartition(rowGroup, run.getRowLabels()));
				assertTrue(method+" columns, seed "+seed, samePartition(colGroup, run.getColumnLabels()));
				assertEquals(12, run.getClusterNodes().size());
			}
		}
	}

	@Test
	public void skipsTheConstantFirstSingularVectorAfterScaling() {
		// After scaling, the first singular vectors are nearly constant and carry no checkerboard;
		// on this data, clustering with them as well picks the wrong vectors
		for (String method: new String[] {RunSpectralBicluster.BISTOCHASTIC, RunSpectralBicluster.SCALE}) {
			int[] rowGroup = new int[200], colGroup = new int[12];
			double[][] values = checkerboard(200, 12, 2, 4, 10, 1, rowGroup, colGroup);
			CyNetwork net = new NetworkTestSupport().getNetwork();
			String[] attrs = network(net, values);
			RunSpectralBicluster run = new RunSpectralBicluster(net, attrs, monitor, context(2, 4, method));
			run.cluster(false);
			assertTrue(method, samePartition(rowGroup, run.getRowLabels()));
			assertTrue(method, samePartition(colGroup, run.getColumnLabels()));
		}
	}

	@Test
	public void resultsAreTheSameEachTime() {
		int[] rowGroup = new int[80], colGroup = new int[15];
		double[][] values = checkerboard(80, 15, 3, 3, 25, 4, rowGroup, colGroup);   // Very noisy
		int[][] first = null;
		for (int run = 0; run < 3; run++) {
			CyNetwork net = new NetworkTestSupport().getNetwork();
			String[] attrs = network(net, values);
			RunSpectralBicluster spectral = new RunSpectralBicluster(net, attrs, monitor, context(3, 3, RunSpectralBicluster.BISTOCHASTIC));
			spectral.cluster(false);
			int[][] labels = {spectral.getRowLabels(), spectral.getColumnLabels()};
			if (first == null) first = labels;
			assertArrayEquals(first[0], labels[0]);
			assertArrayEquals(first[1], labels[1]);
		}
	}

	@Test
	public void missingValuesAreFilledWithTheRowMean() {
		double[][] data = {{1, Double.NaN, 3}, {Double.NaN, Double.NaN, Double.NaN}, {4, 5, 6}};
		RunSpectralBicluster.fillMissing(data);
		assertEquals(2, data[0][1], 0);
		assertEquals(19.0/5, data[1][0], 1e-15);    // A row with no values gets the overall mean
		// And the algorithm still recovers a checkerboard with a few values missing
		int[] rowGroup = new int[90], colGroup = new int[16];
		double[][] values = checkerboard(90, 16, 3, 2, 2, 6, rowGroup, colGroup);
		Random random = new Random(2);
		for (double[] row: values) for (int j = 0; j < row.length; j++) if (random.nextDouble() < 0.03) row[j] = Double.NaN;
		CyNetwork net = new NetworkTestSupport().getNetwork();
		String[] attrs = network(net, values);
		RunSpectralBicluster run = new RunSpectralBicluster(net, attrs, monitor, context(3, 2, RunSpectralBicluster.BISTOCHASTIC));
		run.cluster(false);
		assertTrue(samePartition(rowGroup, run.getRowLabels()));
		assertTrue(samePartition(colGroup, run.getColumnLabels()));
	}

	@Test
	public void heatMapMatrixGroupsRowsAndColumnsByCluster() {
		int[] rowGroup = new int[60], colGroup = new int[12];
		double[][] values = checkerboard(60, 12, 2, 3, 1, 7, rowGroup, colGroup);
		CyNetwork net = new NetworkTestSupport().getNetwork();
		String[] attrs = network(net, values);
		RunSpectralBicluster run = new RunSpectralBicluster(net, attrs, monitor, context(2, 3, RunSpectralBicluster.SCALE));
		run.cluster(false);
		CyMatrix m = run.getBiclusterMatrix();
		assertEquals(60, m.nRows());
		assertEquals(12, m.nColumns());
		int[] rowClusters = run.getRowClustersArray(), colClusters = run.getColClustersArray();
		for (int i = 1; i < rowClusters.length; i++) assertTrue(rowClusters[i] >= rowClusters[i-1]);
		for (int j = 1; j < colClusters.length; j++) assertTrue(colClusters[j] >= colClusters[j-1]);
		// Each cell is the original value of that node and column
		for (int i = 0; i < 60; i++) {
			int node = Integer.parseInt(m.getRowLabel(i).substring(1));
			assertEquals(run.getRowLabels()[node] + 1, rowClusters[i]);
			for (int j = 0; j < 12; j++) {
				int col = Integer.parseInt(m.getColumnLabel(j).substring(1));
				assertEquals(values[node][col], m.doubleValue(i, j), 0);
			}
		}
		// Bicluster r*3 + c + 1 is row cluster r against column cluster c
		for (Map.Entry<Integer, List<Integer>> entry: run.getClusterRows().entrySet()) {
			int r = (entry.getKey() - 1) / 3, c = (entry.getKey() - 1) % 3;
			for (int row: entry.getValue()) assertEquals(r, run.getRowLabels()[row]);
			for (int col: run.getClusterCols().get(entry.getKey())) assertEquals(c, run.getColumnLabels()[col]);
		}
	}

	@Test
	public void tooFewColumnsComputesFewerSingularVectors() {
		int[] rowGroup = new int[40], colGroup = new int[4];
		double[][] values = checkerboard(40, 4, 2, 2, 1, 8, rowGroup, colGroup);
		CyNetwork net = new NetworkTestSupport().getNetwork();
		String[] attrs = network(net, values);
		RunSpectralBicluster run = new RunSpectralBicluster(net, attrs, monitor, context(2, 2, RunSpectralBicluster.BISTOCHASTIC));
		assertTrue(run.cluster(false) != null);     // 6 + 1 vectors wanted, only 4 possible
		assertTrue(samePartition(rowGroup, run.getRowLabels()));
		assertTrue(samePartition(colGroup, run.getColumnLabels()));
	}
}
