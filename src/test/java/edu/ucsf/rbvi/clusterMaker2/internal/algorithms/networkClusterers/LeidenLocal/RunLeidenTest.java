package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.LeidenLocal;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;

import java.util.Arrays;

import org.junit.Test;

public class RunLeidenTest {
	// Zachary's karate club
	private static final int[][] KARATE = {
		{1,2,3,4,5,6,7,8,10,11,12,13,17,19,21,31}, {2,3,7,13,17,19,21,30}, {3,7,8,9,13,27,28,32}, {7,12,13}, 
		{6,10}, {6,10,16}, {16}, {}, {30,32,33}, {33}, {}, {}, {}, {33}, {32,33}, {32,33}, {}, {}, {32,33}, {33}, 
		{32,33}, {}, {32,33}, {25,27,29,32,33}, {25,27,31}, {31}, {29,33}, {33}, {31,33}, {32,33}, {32,33}, 
		{32,33}, {33}, {}};

	private static RunLeiden make(int[][] neighbors, boolean modularity, double resolution, long seed, boolean cancelled) {
		int edges = Arrays.stream(neighbors).mapToInt(row -> row.length).sum();
		int[] sources = new int[edges];
		int[] targets = new int[edges];
		double[] weights = new double[edges];
		Arrays.fill(weights, 1.0);
		int count = 0;
		for (int i = 0; i < neighbors.length; i++) {
			for (int j: neighbors[i]) {
				sources[count] = i;
				targets[count++] = j;
			}
		}
		return new RunLeiden(neighbors.length, sources, targets, weights, modularity, resolution, 0.01, seed, () -> cancelled);
	}

	@Test
	public void testKarate() {
		for (int seed = 0; seed < 20; seed++) {
			RunLeiden leiden = make(KARATE, true, 1.0, seed, false);
			int[] membership = leiden.run(10);
			// This is the best possible modularity
			assertEquals(0.4198, leiden.getModularity(membership), 1e-4);
			assertEquals(3, Arrays.stream(membership).max().getAsInt());
			assertArrayEquals(membership, make(KARATE, true, 1.0, seed, false).run(10));
		}
	}

	@Test
	public void testCPM() {
		// Two triangles with one edge between them, and a node without any edges
		int[][] neighbors = {{1,2,3}, {2}, {}, {4,5}, {5}, {}, {}};
		int[] membership = make(neighbors, false, 0.5, 1, false).run(10);
		assertEquals(membership[0], membership[1]);
		assertEquals(membership[0], membership[2]);
		assertEquals(membership[3], membership[4]);
		assertEquals(membership[3], membership[5]);
		assertNotEquals(membership[0], membership[3]);
		assertEquals(2, membership[6]);

		// The resolution is higher than any possible density
		assertEquals(6, Arrays.stream(make(neighbors, false, 1.5, 1, false).run(10)).max().getAsInt());
		// Everything that is connected
		assertEquals(1, Arrays.stream(make(neighbors, false, 0.0, 1, false).run(10)).max().getAsInt());
	}

	@Test
	public void testCancel() {
		// It only checks this sometimes, so it needs enough nodes
		int[][] neighbors = new int[10000][];
		for (int i = 0; i < neighbors.length; i++) neighbors[i] = new int[] {(i+1) % neighbors.length};
		assertNull(make(neighbors, true, 1.0, 1, true).run(10));
	}
}
