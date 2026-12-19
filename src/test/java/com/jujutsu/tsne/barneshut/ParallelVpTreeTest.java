package com.jujutsu.tsne.barneshut;

import static org.junit.Assert.assertEquals;

import java.util.concurrent.ForkJoinPool;

import org.junit.Test;

public class ParallelVpTreeTest {
	private static final DataPoint[] POINTS = {
		new DataPoint(1, 0, new double[] {0}), new DataPoint(1, 1, new double[] {1}), new DataPoint(1, 2, new double[] {5})
	};

	private static ParallelVpTree<DataPoint> tree(ForkJoinPool pool) {
		ParallelVpTree<DataPoint> tree = new ParallelVpTree<>(pool);
		tree.create(POINTS.clone());
		return tree;
	}

	@Test
	public void searchesForEveryPoint() {
		ForkJoinPool pool = new ForkJoinPool(2);
		ParallelVpTree<DataPoint> tree = tree(pool);
		assertEquals(3, tree.searchMultiple(tree, POINTS, 2).size());
		pool.shutdown();
	}

	@Test(expected = RuntimeException.class)
	public void reportsAFailedSearch() {
		ForkJoinPool pool = new ForkJoinPool(2);
		ParallelVpTree<DataPoint> tree = tree(pool);
		pool.shutdownNow();
		tree.searchMultiple(tree, POINTS, 2);
	}
}
