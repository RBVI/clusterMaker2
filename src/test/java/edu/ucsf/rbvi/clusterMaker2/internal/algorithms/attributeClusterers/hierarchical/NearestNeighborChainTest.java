package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hierarchical;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import org.junit.Test;

public class NearestNeighborChainTest {
	private static final ClusterMethod[] METHODS = {
		ClusterMethod.AVERAGE_LINKAGE, ClusterMethod.MAXIMUM_LINKAGE, ClusterMethod.WARD_LINKAGE
	};

	private static double[][] points(int n, boolean ties) {
		Random random = new Random(n);
		double[][] points = new double[n][3];
		for (double[] point: points)
			for (int i = 0; i < point.length; i++)
				point[i] = ties ? random.nextInt(3) : random.nextGaussian();
		return points;
	}

	private static double squared(double[] a, double[] b) {
		double sum = 0;
		for (int i = 0; i < a.length; i++)
			sum += (a[i]-b[i])*(a[i]-b[i]);
		return sum;
	}

	private static double[][] distances(double[][] points) {
		double[][] distances = new double[points.length][points.length];
		for (int i = 0; i < points.length; i++)
			for (int j = 0; j < points.length; j++)
				distances[i][j] = Math.sqrt(squared(points[i], points[j]));
		return distances;
	}

	// The definition of the distance between two clusters, calculated from all of their members
	private static double linkage(ClusterMethod method, double[][] points, Set<Integer> a, Set<Integer> b) {
		double max = 0, sum = 0;
		double[] centerA = new double[3], centerB = new double[3];
		for (int i: a) {
			for (int j: b) {
				double distance = Math.sqrt(squared(points[i], points[j]));
				max = Math.max(max, distance);
				sum += distance;
			}
		}
		for (int d = 0; d < 3; d++) {
			for (int i: a) centerA[d] += points[i][d]/a.size();
			for (int j: b) centerB[d] += points[j][d]/b.size();
		}
		switch (method) {
			case MAXIMUM_LINKAGE: return max;
			case AVERAGE_LINKAGE: return sum/(a.size()*b.size());
			default: return Math.sqrt(2.0*a.size()*b.size()/(a.size()+b.size())*squared(centerA, centerB));
		}
	}

	// Replays the merges, and checks each one against the definition.  Without ties, each
	// merge must also be of the closest pair of clusters.
	private static void check(ClusterMethod method, int n, boolean ties) {
		double[][] points = points(n, ties);
		TreeNode[] tree = NearestNeighborChain.cluster(distances(points), method);
		assertEquals(n-1, tree.length);

		@SuppressWarnings("unchecked")
		Set<Integer>[] merged = new Set[n-1];
		Set<Set<Integer>> clusters = new java.util.HashSet<>();
		for (int i = 0; i < n; i++)
			clusters.add(singleton(i));

		for (int i = 0; i < tree.length; i++) {
			Set<Integer> left = tree[i].getLeft() < 0 ? merged[-tree[i].getLeft()-1] : singleton(tree[i].getLeft());
			Set<Integer> right = tree[i].getRight() < 0 ? merged[-tree[i].getRight()-1] : singleton(tree[i].getRight());
			double distance = tree[i].getDistance();
			assertEquals(method+" "+i, linkage(method, points, left, right), distance, 1e-7);
			if (i > 0)
				assertTrue(distance >= tree[i-1].getDistance());
			if (!ties) {
				for (Set<Integer> a: clusters)
					for (Set<Integer> b: clusters)
						if (a != b)
							assertTrue(linkage(method, points, a, b) >= distance-1e-9);
			}

			assertTrue(clusters.remove(left));
			assertTrue(clusters.remove(right));
			merged[i] = new TreeSet<>(left);
			merged[i].addAll(right);
			clusters.add(merged[i]);
		}
		assertEquals(1, clusters.size());
	}

	private static Set<Integer> singleton(int i) {
		Set<Integer> set = new TreeSet<>();
		set.add(i);
		return set;
	}

	@Test
	public void alwaysMergesTheClosestClusters() {
		for (ClusterMethod method: METHODS)
			for (int n: new int[] {2, 3, 10, 40})
				check(method, n, false);
	}

	@Test
	public void givesAValidTreeWithTies() {
		for (ClusterMethod method: METHODS)
			for (int n: new int[] {10, 100})
				check(method, n, true);
	}

	@Test
	public void handlesTooFewRows() {
		assertEquals(0, NearestNeighborChain.cluster(new double[1][1], ClusterMethod.AVERAGE_LINKAGE).length);
	}
}
