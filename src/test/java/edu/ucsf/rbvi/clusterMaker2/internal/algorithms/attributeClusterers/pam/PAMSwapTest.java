package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.pam;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Random;

import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.api.DistanceMetric;
import edu.ucsf.rbvi.clusterMaker2.internal.api.Matrix;

public class PAMSwapTest {
	private static double getCost(Matrix distances, int[] medoids) {
		double cost = 0.0;
		for (int i = 0; i < distances.nRows(); i++) {
			double nearest = Double.POSITIVE_INFINITY;
			for (int medoid: medoids) nearest = Math.min(nearest, distances.doubleValue(i, medoid));
			cost += nearest;
		}
		return cost;
	}

	private static void check(int seed, DistanceMetric metric) {
		Random random = new Random(seed);
		int n = 6 + random.nextInt(40);
		int columns = 2 + random.nextInt(5);
		double[][] data = new double[n][columns];
		for (double[] row: data)
			for (int j = 0; j < columns; j++) row[j] = random.nextGaussian();
		CyMatrix matrix = CyMatrixFactory.makeSmallMatrix(null, n, columns, data);
		Matrix distances = matrix.getDistanceMatrix(metric);

		for (int k = 1; k < Math.min(n, 9); k++) {
			PAM pam = new PAM(null, matrix, metric);
			double cost = pam.cluster(k).getCost();
			assertEquals(k, pam.medoids.length);
			assertEquals(getCost(distances, pam.medoids), cost, 1e-9);
			// No single swap can be better
			for (int c = 0; c < k; c++) {
				for (int i = 0; i < n; i++) {
					int[] swapped = pam.medoids.clone();
					swapped[c] = i;
					assertTrue(getCost(distances, swapped) > cost - 1e-9);
				}
			}
		}
	}

	@Test
	public void testCannotBeImproved() {
		for (int seed = 0; seed < 60; seed++)
			check(seed, DistanceMetric.EUCLIDEAN);
	}

	/** With two columns, these distances are all 0 or 2, except for rounding errors.  This used to swap forever. */
	@Test(timeout=60000)
	public void testRoundingErrors() {
		for (int seed = 0; seed < 60; seed++)
			check(seed, DistanceMetric.CORRELATION);
		check(326, DistanceMetric.CORRELATION);
	}
}
