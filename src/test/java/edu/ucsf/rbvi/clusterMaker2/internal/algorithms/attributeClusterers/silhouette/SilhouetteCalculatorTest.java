package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.silhouette;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.Clusters;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.api.DistanceMetric;

public class SilhouetteCalculatorTest {
	private final CyMatrix matrix = CyMatrixFactory.makeSmallMatrix(4, 1, new Double[] {0., 1., 2., 50.});

	private void check(int[] labels, double... expected) {
		Silhouettes[] results = {
			SilhouetteCalculator.calculate(matrix, DistanceMetric.EUCLIDEAN, labels),
			SilhouetteCalculator.silhouettes(
				DistanceCalculator.segregations(matrix.getDistanceMatrix(DistanceMetric.EUCLIDEAN), new Clusters(labels)),
				new Clusters(labels))
		};
		for (Silhouettes result: results) {
			assertEquals(expected.length, result.size());
			for (int i = 0; i < expected.length; i++)
				assertEquals(expected[i], result.getSilhouette(i), 1e-6);
		}
	}

	// This is the same as cluster::silhouette in R
	@Test
	public void singleNodeCluster() {
		check(new int[] {0, 0, 0, 1}, 0.97, 1-1/49., 1-1.5/48, 0);
	}

	@Test
	public void oneCluster() {
		check(new int[] {0, 0, 0, 0}, 0, 0, 0, 0);
	}
}
