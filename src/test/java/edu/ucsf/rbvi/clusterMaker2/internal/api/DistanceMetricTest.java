package edu.ucsf.rbvi.clusterMaker2.internal.api;

import static org.junit.Assert.assertEquals;

import java.util.Random;

import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;

public class DistanceMetricTest {
	@Test
	public void testSpearman() {
		double[][] data = {{1, 2, 3, 4}, {10, 20, 30, 25}, {4, 3, 2, 1}, {1, 1, 2, 2}, {5, 5, 5, 5}};
		Matrix distances = CyMatrixFactory.makeSmallMatrix(null, 5, 4, data).getDistanceMatrix(DistanceMetric.SPEARMANS_RANK);
		assertEquals(0.0, distances.doubleValue(0, 0), 1e-12);
		assertEquals(0.2, distances.doubleValue(0, 1), 1e-12);
		assertEquals(2.0, distances.doubleValue(0, 2), 1e-12);
		// Equal values have the average rank
		assertEquals(1 - 2/Math.sqrt(5), distances.doubleValue(0, 3), 1e-12);
		assertEquals(1.0, distances.doubleValue(0, 4), 1e-12);
	}

	/** Only the columns that both of the rows have can be used.  This used to compare different columns, or fail. */
	@Test
	public void testSpearmanWithMissingValues() {
		double x = Double.NaN;
		double[][] data = {{x, 1, 2, 3, 9}, {7, 10, 20, 30, x}, {x, x, x, x, 1}};
		Matrix distances = CyMatrixFactory.makeSmallMatrix(null, 3, 5, data).getDistanceMatrix(DistanceMetric.SPEARMANS_RANK);
		assertEquals(0.0, distances.doubleValue(0, 1), 1e-12);
		assertEquals(0.0, distances.doubleValue(1, 2), 1e-12);
	}

	@Test
	public void testRowDistance() {
		Random random = new Random(1);
		double[][] data = new double[20][20];
		for (double[] row: data)
			for (int i = 0; i < row.length; i++)
				row[i] = random.nextInt(10) == 0 ? Double.NaN : random.nextInt(5);
		CyMatrix matrix = CyMatrixFactory.makeSmallMatrix(null, 20, 20, data);
		for (DistanceMetric metric: DistanceMetric.values()) {
			DistanceMetric.RowDistance distance = metric.getRowDistance(matrix);
			for (int i = 0; i < 20; i++)
				for (int j = 0; j < 20; j++)
					assertEquals(metric.toString(), metric.getMetric(matrix, matrix, i, j), distance.get(i, j), 1e-12);
		}
	}
}
