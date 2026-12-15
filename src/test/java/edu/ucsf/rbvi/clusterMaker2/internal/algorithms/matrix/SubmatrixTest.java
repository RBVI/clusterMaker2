package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.api.Matrix;

public class SubmatrixTest {
	private void check(Matrix matrix) {
		for (int row = 0; row < 5; row++)
			for (int column = 0; column < 5; column++)
				matrix.setValue(row, column, 10.0*row+column);
		Matrix subset = matrix.submatrix(new int[] {1, 3, 4});
		assertEquals(3, subset.nRows());
		assertEquals(13, subset.doubleValue(0, 1), 0);
		// This used to be a subset of the original matrix
		Matrix subsubset = subset.submatrix(new int[] {2, 1});
		assertEquals(2, subsubset.nRows());
		assertEquals(43, subsubset.doubleValue(0, 1), 0);
		assertEquals(34, subsubset.doubleValue(1, 0), 0);
	}

	@Test
	public void simple() {
		check(new SimpleMatrix(5, 5));
	}

	@Test
	public void colt() {
		check(new ColtMatrix(5, 5));
	}

	@Test
	public void ojAlgo() {
		check(new OjAlgoMatrix(5, 5));
	}
}
