package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.dimensionalityReduction.umapLocal;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Random;

import org.junit.Test;

public class RunUMAPTest {
	private static double[][] run(double[][] data, int neighbors, RunUMAP.Metric metric, boolean cancelled) {
		return new RunUMAP(data, neighbors, 0.1, metric, 0, 1, () -> cancelled, progress -> {}).run();
	}

	/** These are the values that umap-learn uses */
	@Test
	public void testCurve() {
		assertArrayEquals(new double[] {1.577, 0.895}, RunUMAP.fitCurve(0.1), 1e-3);
		assertArrayEquals(new double[] {0.583, 1.334}, RunUMAP.fitCurve(0.5), 1e-3);
	}

	@Test
	public void testMemberships() {
		double[] memberships = RunUMAP.getMemberships(new double[] {1, 2, 3, 4, 5, 6, 7}, 8);
		double total = 0.0;
		for (double value: memberships) total += value;
		assertEquals(1.0, memberships[0], 0.0);
		assertEquals(3.0, total, 1e-4);
	}

	@Test
	public void testGroups() {
		Random random = new Random(1);
		double[][] data = new double[150][5];
		for (int i = 0; i < data.length; i++)
			for (int j = 0; j < 5; j++)
				data[i][j] = random.nextGaussian() + (i%3 == j ? 15 : 0);
		for (RunUMAP.Metric metric: RunUMAP.Metric.values()) {
			double[][] result = run(data, 15, metric, false);
			double same = 0.0;
			double different = Double.POSITIVE_INFINITY;
			for (int i = 0; i < data.length; i++) {
				double closest = Double.POSITIVE_INFINITY;
				for (int j = 0; j < data.length; j++) {
					double distance = Math.hypot(result[i][0]-result[j][0], result[i][1]-result[j][1]);
					if (i%3 != j%3) different = Math.min(different, distance);
					else if (i != j) closest = Math.min(closest, distance);
				}
				same = Math.max(same, closest);
			}
			assertTrue(metric+": "+same+" "+different, same < different);
			assertArrayEquals(result, run(data, 15, metric, false));
		}
	}

	@Test
	public void testUnusualData() {
		// All the same, more neighbors than there are points, and only one column
		for (double[][] data: new double[][][] {new double[10][3], {{1}, {2}, {3}, {10}}, {{1, 5}, {2, 3}, {2, 3}}})
			for (RunUMAP.Metric metric: RunUMAP.Metric.values())
				for (double[] point: run(data, 15, metric, false))
					assertTrue(Double.isFinite(point[0]) && Double.isFinite(point[1]));
		assertNull(run(new double[10][3], 5, RunUMAP.Metric.EUCLIDEAN, true));
	}

	@Test
	public void testScaleColumns() {
		double[][] data = {{1, 0.1}, {3, 0.1}, {5, 0.1}};
		UMAPLocal.scaleColumns(data);
		assertArrayEquals(new double[] {-Math.sqrt(1.5), 0}, data[0], 1e-9);
		assertArrayEquals(new double[] {0, 0}, data[1], 1e-9);
	}
}
