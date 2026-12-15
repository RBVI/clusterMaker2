package com.jujutsu.tsne.barneshut;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Random;

import org.junit.Test;

public class FlatSPTreeTest {
	// Includes several points in the same place, and some that are extremely close
	private static double[] makePoints(int n) {
		Random random = new Random(1);
		double[] points = new double[2*n];
		for (int i = 0; i < points.length; i++)
			points[i] = random.nextGaussian()*5;
		for (int i = 0; i < 5; i++) {
			points[2*i] = points[0];
			points[2*i + 1] = points[1];
			points[2*i + 20] = points[20] + i*1e-15;
			points[2*i + 21] = points[21];
		}
		return points;
	}

	private static double getForce(double[] points, int index, double[] force) {
		double sum = 0.0;
		for (int i = 0; i < points.length/2; i++) {
			if (i == index) continue;
			double dx = points[2*index] - points[2*i];
			double dy = points[2*index + 1] - points[2*i + 1];
			double q = 1/(1 + dx*dx + dy*dy);
			sum += q;
			force[0] += q*q*dx;
			force[1] += q*q*dy;
		}
		return sum;
	}

	@Test(timeout=20000)
	public void testAccuracy() {
		double[] points = makePoints(500);
		FlatSPTree.Search search = new FlatSPTree(2, points, 500).new Search();
		for (int i = 0; i < 500; i++) {
			double[] expected = new double[2];
			double sum = getForce(points, i, expected);
			double[] force = new double[2];
			assertEquals(sum, search.computeNonEdgeForces(i, 1e-9, force), 1e-9);
			assertEquals(expected[0], force[0], 1e-9);
			assertEquals(expected[1], force[1], 1e-9);

			assertEquals(sum, search.computeNonEdgeForces(i, 0.5, new double[2]), 0.1*sum);
		}
	}

	/** This should always make the same choices as the original tree, unless there are points in the same place */
	@Test
	public void testSameAsSPTree() {
		Random random = new Random(2);
		double[] points = new double[1000];
		for (int i = 0; i < points.length; i++) points[i] = random.nextGaussian() * (1 + i%2);
		SPTree tree = new SPTree(2, points, 500);
		FlatSPTree.Search search = new FlatSPTree(2, points, 500).new Search();
		for (int i = 0; i < 500; i++) {
			double[] expected = new double[2];
			double[] sum = new double[1];
			tree.computeNonEdgeForces(i, 0.9, expected, sum);
			double[] force = new double[2];
			assertEquals(sum[0], search.computeNonEdgeForces(i, 0.9, force), 1e-9);
			assertEquals(expected[0], force[0], 1e-9);
			assertEquals(expected[1], force[1], 1e-9);
		}
	}

	@Test(timeout=20000)
	public void testAllTheSame() {
		double[] force = new double[2];
		double sum = new FlatSPTree(2, new double[20], 10).new Search().computeNonEdgeForces(3, 0.5, force);
		assertEquals(9.0, sum, 1e-12);
		assertTrue(force[0] == 0.0 && force[1] == 0.0);
	}
}
