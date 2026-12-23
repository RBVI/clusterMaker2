package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.MCL;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.ColtMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.api.Matrix;

/**
 * A square matrix for MCL that only stores the cells that aren't zero.  Each column is a
 * separate pair of arrays, so the columns can be calculated in parallel.
 *
 * The columns always add up to 1.
 *
 * Nothing here takes time or memory in proportion to the square of the size (except reading
 * a dense input matrix).  A new column is built in a scratch column that belongs to the
 * thread, and only the rows that were touched are read and cleared afterwards.  The values
 * are always added up in the order of their rows, so the results are exactly the same as
 * adding up whole dense columns.
 */
class MCLMatrix {
	private final int size;
	// The rows in each column that aren't zero, in order, and their values
	private final int[][] rows;
	private final double[][] values;
	private final double[] residuals;
	// Shared by the matrices of one run, so each thread only ever has one
	private final ThreadLocal<Scratch> scratches;

	private MCLMatrix(int size, ThreadLocal<Scratch> scratches) {
		this.size = size;
		this.scratches = scratches;
		rows = new int[size][];
		values = new double[size][];
		residuals = new double[size];
	}

	private MCLMatrix(int size) {
		this(size, ThreadLocal.withInitial(() -> new Scratch(size)));
	}

	/**
	 * A column that's being built.  The rows that were touched are listed in {@code touched},
	 * and only those have to be cleared.  A row can be touched and still be 0.
	 */
	private static class Scratch {
		final double[] cells;
		final boolean[] isTouched;
		int[] touched = new int[16];
		int nTouched = 0;

		Scratch(int size) {
			cells = new double[size];
			isTouched = new boolean[size];
		}

		void add(int row, double value) {
			if (!isTouched[row]) {
				isTouched[row] = true;
				if (nTouched == touched.length)
					touched = Arrays.copyOf(touched, 2*touched.length);
				touched[nTouched++] = row;
			}
			cells[row] += value;
		}

		/**
		 * Put the touched rows in order.  When most of the rows were touched, it's quicker to
		 * look through all of them.
		 */
		void sort() {
			int size = cells.length;
			if ((long)nTouched*(32 - Integer.numberOfLeadingZeros(nTouched)) < size) {
				Arrays.sort(touched, 0, nTouched);
			} else {
				int i = 0;
				for (int row = 0; row < size; row++)
					if (isTouched[row]) touched[i++] = row;
			}
		}

		/** Add up the touched cells, in the order of their rows */
		double sum() {
			double sum = 0;
			for (int i = 0; i < nTouched; i++)
				sum += cells[touched[i]];
			return sum;
		}

		void clear() {
			for (int i = 0; i < nTouched; i++) {
				cells[touched[i]] = 0.0;
				isTouched[touched[i]] = false;
			}
			nTouched = 0;
		}
	}

	/**
	 * Create a normalized matrix from a distance matrix.  Missing values are treated as 0.
	 * A sparse matrix is read without looking at the cells that weren't set.
	 */
	static MCLMatrix create(Matrix matrix) {
		if (matrix instanceof ColtMatrix && !((ColtMatrix)matrix).isIndexed())
			return create((ColtMatrix)matrix);

		MCLMatrix result = new MCLMatrix(matrix.nColumns());
		IntStream.range(0, result.size).parallel().forEach(column -> {
			Scratch scratch = result.scratches.get();
			for (int row = 0; row < result.size; row++) {
				double value = matrix.doubleValue(row, column);
				if (!Double.isNaN(value) && value != 0.0)
					scratch.add(row, value);
			}
			// The rows were touched in order
			result.setColumn(column, scratch, scratch.sum());
		});
		return result;
	}

	private static MCLMatrix create(ColtMatrix matrix) {
		int size = matrix.nColumns();
		// Collect the cells that were set, by column.  (getNonZeros() would visit every cell.)
		int[] counts = new int[size];
		matrix.getColtMatrix().forEachNonZero((row, column, value) -> {
			synchronized (counts) { counts[column]++; }
			return value; // Unchanged
		});
		int[][] columnRows = new int[size][];
		double[][] columnValues = new double[size][];
		for (int column = 0; column < size; column++) {
			columnRows[column] = new int[counts[column]];
			columnValues[column] = new double[counts[column]];
		}
		int[] filled = new int[size];
		matrix.getColtMatrix().forEachNonZero((row, column, value) -> {
			synchronized (filled) {
				int i = filled[column]++;
				columnRows[column][i] = row;
				columnValues[column][i] = value;
			}
			return value;
		});

		MCLMatrix result = new MCLMatrix(size);
		IntStream.range(0, size).parallel().forEach(column -> {
			Scratch scratch = result.scratches.get();
			int[] cRows = columnRows[column];
			double[] cValues = columnValues[column];
			for (int i = 0; i < cRows.length; i++)
				if (!Double.isNaN(cValues[i]))
					scratch.add(cRows[i], cValues[i]);
			scratch.sort();
			result.setColumn(column, scratch, scratch.sum());
			columnRows[column] = null;
			columnValues[column] = null;
		});
		return result;
	}

	/**
	 * Do one iteration of MCL: expansion (multiply the matrix by itself), inflation (raise
	 * each of the cells to a power), and then removing any cells that are too small.  The
	 * columns are normalized after each step.
	 *
	 * This runs in the current ForkJoinPool.
	 *
	 * @param inflation the power to raise each cell to
	 * @param threshold cells that are this small, or smaller, are set to 0
	 * @param canceled checked before each column.  If it's true, the result isn't complete.
	 * @return the new matrix
	 */
	MCLMatrix iterate(double inflation, double threshold, BooleanSupplier canceled) {
		MCLMatrix result = new MCLMatrix(size, scratches);
		IntStream.range(0, size).parallel().forEach(column -> {
			if (canceled.getAsBoolean()) return;
			Scratch scratch = scratches.get();

			// Expand: the new column is a weighted sum of the columns it refers to
			int[] columnRows = rows[column];
			double[] columnValues = values[column];
			double[] cells = scratch.cells;
			long work = 0;
			for (int i = 0; i < columnRows.length; i++)
				work += rows[columnRows[i]].length;
			if (work < size/4) {
				// Only a few rows can be touched, so keep track of them
				for (int i = 0; i < columnRows.length; i++) {
					double weight = columnValues[i];
					int[] otherRows = rows[columnRows[i]];
					double[] otherValues = values[columnRows[i]];
					for (int j = 0; j < otherRows.length; j++)
						scratch.add(otherRows[j], weight*otherValues[j]);
				}
				scratch.sort();
			} else {
				// Many rows will be touched, so it's quicker to look through all of them afterwards
				for (int i = 0; i < columnRows.length; i++) {
					double weight = columnValues[i];
					int[] otherRows = rows[columnRows[i]];
					double[] otherValues = values[columnRows[i]];
					if (otherRows.length == size) {
						for (int row = 0; row < size; row++)
							cells[row] += weight*otherValues[row];
					} else {
						for (int j = 0; j < otherRows.length; j++)
							cells[otherRows[j]] += weight*otherValues[j];
					}
				}
				// Cells that are still 0 don't change anything below, so they don't need to be touched
				for (int row = 0; row < size; row++)
					if (cells[row] != 0.0) scratch.add(row, 0.0);
			}
			double sum = scratch.sum();

			// Inflate
			double inflatedSum = 0;
			for (int i = 0; i < scratch.nTouched; i++) {
				int row = scratch.touched[i];
				if (cells[row] == 0.0) continue;
				double value = Math.pow(sum == 0.0 ? cells[row] : cells[row]/sum, inflation);
				// This also removes NaNs, which we'd get from a negative value
				if (!(value > threshold)) value = 0.0;
				cells[row] = value;
				inflatedSum += value;
			}
			result.setColumn(column, scratch, inflatedSum);
		});
		return result;
	}

	/**
	 * Normalize a column, store the cells that aren't zero, and clear the scratch column,
	 * whose touched rows must be in order.  A column that adds up to 0 gets a 1 on the
	 * diagonal, so a node without any edges stays by itself.
	 */
	private void setColumn(int column, Scratch scratch, double sum) {
		double[] cells = scratch.cells;
		if (sum == 0.0) {
			if (!scratch.isTouched[column]) {
				scratch.add(column, 0.0);
				scratch.sort();
			}
			cells[column] = 1.0;
			sum = 1.0;
		}
		int count = 0;
		for (int i = 0; i < scratch.nTouched; i++)
			if (cells[scratch.touched[i]] != 0.0) count++;

		int[] columnRows = new int[count];
		double[] columnValues = new double[count];
		double newSum = 0;
		double sumSquares = 0;
		int c = 0;
		for (int i = 0; i < scratch.nTouched; i++) {
			int row = scratch.touched[i];
			if (cells[row] == 0.0) continue;
			double value = cells[row]/sum;
			columnRows[c] = row;
			columnValues[c++] = value;
			newSum += value;
			sumSquares += value*value;
		}
		rows[column] = columnRows;
		values[column] = columnValues;
		residuals[column] = newSum - sumSquares;
		scratch.clear();
	}

	double getValue(int row, int column) {
		int i = Arrays.binarySearch(rows[column], row);
		return i < 0 ? 0.0 : values[column][i];
	}

	/** The number of cells that aren't zero */
	long getNonZeroCount() {
		long count = 0;
		for (int[] columnRows: rows)
			count += columnRows == null ? 0 : columnRows.length;
		return count;
	}

	/**
	 * The largest difference between the sum and the sum of squares of a column.  This is 0
	 * when every column has a single value, which means that MCL has converged.
	 */
	double getResidual() {
		return Math.max(0.0, Arrays.stream(residuals).max().orElse(0.0));
	}

	/**
	 * Find the nodes that are connected to each other, directly or indirectly.
	 *
	 * @return for each node, the lowest numbered node that it's connected to, which might be itself
	 */
	int[] getComponents() {
		int[] parent = new int[size];
		for (int i = 0; i < size; i++)
			parent[i] = i;
		for (int column = 0; column < size; column++) {
			for (int row: rows[column]) {
				int a = find(parent, row);
				int b = find(parent, column);
				parent[Math.max(a, b)] = Math.min(a, b);
			}
		}
		for (int i = 0; i < size; i++)
			parent[i] = find(parent, i);
		return parent;
	}

	private static int find(int[] parent, int node) {
		while (parent[node] != node) {
			parent[node] = parent[parent[node]];
			node = parent[node];
		}
		return node;
	}
}
