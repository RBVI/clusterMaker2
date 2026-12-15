package com.jujutsu.tsne.barneshut;

import java.util.Arrays;

/**
 * The same space-partitioning tree as {@link SPTree}, but with all of the cells in a few arrays.  This is
 * much faster to build and to search, and it can be searched by many threads at once.
 */
class FlatSPTree {
	// Points that are closer than this (relative to the size of the tree) are kept in the same cell
	private static final double MIN_SCALE = 1.0 / (1L << 45);

	private final int dimension;
	private final int noChildren;
	private final double[] data;
	private final double[] rootWidth;

	private int cells = 1;
	private double[] centerOfMass;
	private double[] corner;
	// Size of the cell, relative to the root
	private double[] scale;
	private double[] maxWidth;
	private int[] size;
	// First point in the cell for leaves
	private int[] point;
	// First child of the cell.  0 for leaves.
	private int[] children;

	FlatSPTree(int dimension, double[] data, int n) {
		this.dimension = dimension;
		this.data = data;
		noChildren = 1 << dimension;
		rootWidth = new double[dimension];

		int capacity = 4*n + noChildren + 1;
		centerOfMass = new double[capacity*dimension];
		corner = new double[capacity*dimension];
		scale = new double[capacity];
		maxWidth = new double[capacity];
		size = new int[capacity];
		point = new int[capacity];
		children = new int[capacity];

		for (int d = 0; d < dimension; d++) {
			double min = Double.POSITIVE_INFINITY;
			double max = Double.NEGATIVE_INFINITY;
			double mean = 0.0;
			for (int i = 0; i < n; i++) {
				double value = data[i*dimension + d];
				mean += value;
				min = Math.min(min, value);
				max = Math.max(max, value);
			}
			mean /= n;
			corner[d] = mean;
			rootWidth[d] = Math.max(max - mean, mean - min) + 1e-5;
			maxWidth[0] = Math.max(maxWidth[0], rootWidth[d]);
		}
		scale[0] = 1.0;

		for (int i = 0; i < n; i++)
			insert(i);
	}

	private void insert(int index) {
		int cell = 0;
		while (true) {
			if (children[cell] == 0) {
				if (size[cell] == 0)
					point[cell] = index;
				if (size[cell] == 0 || scale[cell] < MIN_SCALE || isSame(point[cell], index)) {
					add(cell, index, 1);
					return;
				}
				subdivide(cell);
			}
			add(cell, index, 1);
			cell = getChild(cell, index);
		}
	}

	private void subdivide(int cell) {
		if (cells + noChildren > scale.length) {
			int capacity = 2*scale.length;
			centerOfMass = Arrays.copyOf(centerOfMass, capacity*dimension);
			corner = Arrays.copyOf(corner, capacity*dimension);
			scale = Arrays.copyOf(scale, capacity);
			maxWidth = Arrays.copyOf(maxWidth, capacity);
			size = Arrays.copyOf(size, capacity);
			point = Arrays.copyOf(point, capacity);
			children = Arrays.copyOf(children, capacity);
		}
		for (int i = 0; i < noChildren; i++) {
			int child = cells + i;
			scale[child] = scale[cell] / 2;
			maxWidth[child] = maxWidth[cell] / 2;
			for (int d = 0; d < dimension; d++) {
				double offset = rootWidth[d] * scale[child];
				corner[child*dimension + d] = corner[cell*dimension + d] + ((i >> d & 1) == 1 ? -offset : offset);
			}
		}
		children[cell] = cells;
		cells += noChildren;

		// Move the existing point, and any others in the same place
		int child = getChild(cell, point[cell]);
		point[child] = point[cell];
		add(child, point[cell], size[cell]);
	}

	private void add(int cell, int index, int count) {
		int oldSize = size[cell];
		size[cell] += count;
		for (int d = 0; d < dimension; d++) {
			int i = cell*dimension + d;
			centerOfMass[i] = (centerOfMass[i]*oldSize + data[index*dimension + d]*count) / size[cell];
		}
	}

	private int getChild(int cell, int index) {
		int child = children[cell];
		for (int d = 0; d < dimension; d++)
			if (data[index*dimension + d] < corner[cell*dimension + d])
				child += 1 << d;
		return child;
	}

	private boolean isSame(int index1, int index2) {
		for (int d = 0; d < dimension; d++)
			if (data[index1*dimension + d] != data[index2*dimension + d])
				return false;
		return true;
	}

	/**
	 * Each thread needs one of these to calculate forces
	 */
	class Search {
		private int[] stack = new int[64*noChildren];
		private final double[] difference = new double[dimension];

		/**
		 * Compute non-edge forces using the Barnes-Hut algorithm
		 *
		 * @param index the point to calculate the forces for
		 * @param force the force is added to this
		 * @return the contribution to the normalization
		 */
		double computeNonEdgeForces(int index, double theta, double[] force) {
			// The point doesn't have any effect on itself
			int own = 0;
			while (children[own] != 0)
				own = getChild(own, index);

			double sum = 0.0;
			int depth = 0;
			stack[depth++] = 0;
			while (depth > 0) {
				int cell = stack[--depth];
				int count = cell == own ? size[cell]-1 : size[cell];
				if (count == 0) continue;

				double distance = 0.0;
				for (int d = 0; d < dimension; d++) {
					difference[d] = data[index*dimension + d] - centerOfMass[cell*dimension + d];
					distance += difference[d] * difference[d];
				}

				if (children[cell] == 0 || maxWidth[cell]*maxWidth[cell] < theta*theta*distance) {
					// Use this cell as a summary
					double q = 1.0 / (1.0 + distance);
					double mult = count * q;
					sum += mult;
					mult *= q;
					for (int d = 0; d < dimension; d++)
						force[d] += mult * difference[d];
				} else {
					for (int i = 0; i < noChildren; i++)
						stack[depth++] = children[cell] + i;
				}
			}
			return sum;
		}
	}
}
