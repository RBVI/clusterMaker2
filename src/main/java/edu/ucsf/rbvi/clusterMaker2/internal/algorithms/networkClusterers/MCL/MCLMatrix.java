package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.MCL;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

import edu.ucsf.rbvi.clusterMaker2.internal.api.Matrix;

/**
 * A square matrix for MCL that only stores the cells that aren't zero.  Each column is a
 * separate pair of arrays, so the columns can be calculated in parallel.
 *
 * The columns always add up to 1.
 */
class MCLMatrix {
	private final int size;
	// The rows in each column that aren't zero, in order, and their values
	private final int[][] rows;
	private final double[][] values;
	private final double[] residuals;

	private MCLMatrix(int size) {
		this.size = size;
		rows = new int[size][];
		values = new double[size][];
		residuals = new double[size];
	}

	/**
	 * Create a normalized matrix from a distance matrix.  Missing values are treated as 0.
	 */
	static MCLMatrix create(Matrix matrix) {
		MCLMatrix result = new MCLMatrix(matrix.nColumns());
		IntStream.range(0, result.size).parallel().forEach(column -> {
			double[] cells = new double[result.size];
			double sum = 0;
			for (int row = 0; row < result.size; row++) {
				double value = matrix.doubleValue(row, column);
				if (Double.isNaN(value)) continue;
				cells[row] = value;
				sum += value;
			}
			result.setColumn(column, cells, sum);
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
		MCLMatrix result = new MCLMatrix(size);
		IntStream.range(0, size).parallel().forEach(column -> {
			if (canceled.getAsBoolean()) return;

			// Expand: the new column is a weighted sum of the columns it refers to
			double[] cells = new double[size];
			for (int i = 0; i < rows[column].length; i++)
				addColumn(cells, rows[column][i], values[column][i]);
			double sum = 0;
			for (double cell: cells)
				sum += cell;

			// Inflate
			double inflatedSum = 0;
			for (int row = 0; row < size; row++) {
				if (cells[row] == 0.0) continue;
				double value = Math.pow(sum == 0.0 ? cells[row] : cells[row]/sum, inflation);
				// This also removes NaNs, which we'd get from a negative value
				if (!(value > threshold)) value = 0.0;
				cells[row] = value;
				inflatedSum += value;
			}
			result.setColumn(column, cells, inflatedSum);
		});
		return result;
	}

	private void addColumn(double[] cells, int column, double weight) {
		int[] columnRows = rows[column];
		double[] columnValues = values[column];
		if (columnValues.length == size) {
			// Nothing is missing, so we don't need to look up the rows
			for (int row = 0; row < size; row++)
				cells[row] += weight*columnValues[row];
		} else {
			for (int i = 0; i < columnRows.length; i++)
				cells[columnRows[i]] += weight*columnValues[i];
		}
	}

	/**
	 * Normalize a column and store the cells that aren't zero.  A column that adds up to 0 
	 * gets a 1 on the diagonal, so a node without any edges stays by itself.
	 */
	private void setColumn(int column, double[] cells, double sum) {
		if (sum == 0.0) {
			cells[column] = 1.0;
			sum = 1.0;
		}
		int count = 0;
		for (double cell: cells)
			if (cell != 0.0) count++;

		int[] columnRows = new int[count];
		double[] columnValues = new double[count];
		double newSum = 0;
		double sumSquares = 0;
		int i = 0;
		for (int row = 0; row < size; row++) {
			if (cells[row] == 0.0) continue;
			double value = cells[row]/sum;
			columnRows[i] = row;
			columnValues[i++] = value;
			newSum += value;
			sumSquares += value*value;
		}
		rows[column] = columnRows;
		values[column] = columnValues;
		residuals[column] = newSum - sumSquares;
	}

	double getValue(int row, int column) {
		int i = Arrays.binarySearch(rows[column], row);
		return i < 0 ? 0.0 : values[column][i];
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
