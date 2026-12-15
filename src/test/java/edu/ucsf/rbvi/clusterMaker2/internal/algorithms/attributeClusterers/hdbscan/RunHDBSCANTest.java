package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hdbscan;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

import org.junit.Test;

public class RunHDBSCANTest {
	private static RunHDBSCAN cluster(double[][] points, int minClusterSize, int minSamples, boolean leaf) {
		RunHDBSCAN algorithm = new RunHDBSCAN(points.length, (i, j) -> distance(points[i], points[j]),
		                                      minClusterSize, minSamples, leaf, () -> false, progress -> {});
		assertTrue(algorithm.run());
		return algorithm;
	}

	private static double distance(double[] a, double[] b) {
		double sum = 0;
		for (int i = 0; i < a.length; i++)
			sum += (a[i]-b[i])*(a[i]-b[i]);
		return Math.sqrt(sum);
	}

	private static double[][] line(double... values) {
		return IntStream.range(0, values.length).mapToObj(i -> new double[] {values[i]}).toArray(double[][]::new);
	}

	// There are two groups, the second of which is really two smaller ones, and a point that is
	// far from everything.  The expected values are from sklearn.cluster.HDBSCAN.
	private static final double[][] NESTED = line(0, 1, 2.1, 3.3, 20, 20.5, 21.1, 22, 22.7, 23.5, 100);

	private static final int[] STABLE_LABELS = {1, 1, 1, 1, 0, 0, 0, 0, 0, 0, -1};
	private static final double[] STABLE_PROBABILITIES = 
		{1, 1, 1, 0.9166666667, 1, 1, 1, 1, 1, 1, 0};
	private static final int[] LEAF_LABELS = {0, 0, 0, 0, 1, 1, 1, 2, 2, 2, -1};
	private static final double[] LEAF_PROBABILITIES = 
		{1, 1, 1, 0.9166666667, 1, 1, 1, 1, 1, 1, 0};

	@Test
	public void stableClusters() {
		RunHDBSCAN result = cluster(NESTED, 3, 1, false);
		assertArrayEquals(STABLE_LABELS, result.getLabels());
		assertArrayEquals(STABLE_PROBABILITIES, result.getProbabilities(), 1e-8);
	}

	@Test
	public void leafClusters() {
		RunHDBSCAN result = cluster(NESTED, 3, 1, true);
		assertArrayEquals(LEAF_LABELS, result.getLabels());
		assertArrayEquals(LEAF_PROBABILITIES, result.getProbabilities(), 1e-8);
	}

	// Core distances cause a lot of ties, so this fails if those are handled one at a time
	@Test
	public void orderOfThePointsDoesNotMatter() {
		Random random = new Random(1);
		for (boolean leaf: new boolean[] {false, true}) {
			for (int test = 0; test < 10; test++) {
				double[][] points = new double[150][];
				for (int i = 0; i < points.length; i++)
					points[i] = new double[] {random.nextGaussian()+4*(i%3), random.nextGaussian()};
				List<Integer> order = new ArrayList<>();
				for (int i = 0; i < points.length; i++) order.add(i);
				Collections.shuffle(order, random);
				double[][] shuffled = order.stream().map(i -> points[i]).toArray(double[][]::new);

				RunHDBSCAN result = cluster(points, 5, 5, leaf);
				RunHDBSCAN shuffledResult = cluster(shuffled, 5, 5, leaf);
				assertEquals(result.getNClusters(), shuffledResult.getNClusters());
				for (int i = 0; i < points.length; i++) {
					assertEquals(result.getProbabilities()[order.get(i)], shuffledResult.getProbabilities()[i], 1e-9);
					for (int j = 0; j < i; j++)
						assertEquals(sameCluster(result, order.get(i), order.get(j)), sameCluster(shuffledResult, i, j));
				}
			}
		}
	}

	private static boolean sameCluster(RunHDBSCAN result, int i, int j) {
		return result.getLabels()[i] == result.getLabels()[j];
	}

	@Test
	public void identicalPoints() {
		RunHDBSCAN result = cluster(line(1, 1, 1, 1, 5, 5, 5, 9), 3, 3, false);
		assertArrayEquals(new int[] {0, 0, 0, 0, 1, 1, 1, -1}, result.getLabels());
		assertArrayEquals(new double[] {1, 1, 1, 1, 1, 1, 1, 0}, result.getProbabilities(), 0);

		// There isn't anything to separate these
		result = cluster(line(2, 2, 2, 2, 2, 2), 3, 3, false);
		assertEquals(0, result.getNClusters());
	}

	@Test
	public void missingDistancesAreFarAway() {
		double[][] points = line(0, 1, 2.1, 50, 51, 52.1, Double.NaN);
		assertArrayEquals(new int[] {0, 0, 0, 1, 1, 1, -1}, cluster(points, 3, 2, false).getLabels());
	}

	@Test
	public void cancel() {
		assertFalse(new RunHDBSCAN(NESTED.length, (i, j) -> distance(NESTED[i], NESTED[j]),
		                           3, 1, false, () -> true, progress -> {}).run());
	}
}
