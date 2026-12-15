package com.jujutsu.tsne;

import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * Computes the gradient of the t-SNE cost function, using all of the pairs of points
 */
public interface Gradient extends AutoCloseable {
	/**
	 * @param Y the current solution, with all of the dimensions of the first point, and then the next one
	 * @param exaggeration multiply P by this
	 * @param dY set to the gradient
	 */
	void compute(double[] Y, double exaggeration, double[] dY);

	@Override
	default void close() { }

	/** Creates these for particular probabilities */
	interface Factory {
		Gradient create(double[][] P, int no_dims);
	}

	/**
	 * Combine the sums for each point into the gradient
	 *
	 * @param attraction the sum of P*num*(Yi-Yj) for each point, where num is 1/(1+distance^2)
	 * @param repulsion the sum of num*num*(Yi-Yj) for each point
	 * @param total the sum of num for all of the pairs
	 */
	static double combine(double attraction, double repulsion, double exaggeration, double total) {
		return 4.0 * (exaggeration*attraction - repulsion/total);
	}

	/**
	 * Uses all of the processors
	 */
	static Gradient onProcessors(double[][] P, int no_dims) {
		int n = P.length;
		double[] totals = new double[n];
		double[] repulsions = new double[n*no_dims];
		return (Y, exaggeration, dY) -> {
			IntStream.range(0, (n + 15)/16).parallel().forEach(block -> {
				double[] num = new double[n];
				for (int i = block*16; i < Math.min(n, block*16 + 16); i++) {
					Arrays.fill(num, 1.0);
					for (int d = 0; d < no_dims; d++) {
						double y = Y[i*no_dims + d];
						for (int j = 0; j < n; j++) {
							double diff = y - Y[j*no_dims + d];
							num[j] += diff*diff;
						}
					}
					for (int j = 0; j < n; j++) num[j] = 1.0 / num[j];
					num[i] = 0.0;

					double total = 0.0;
					for (int j = 0; j < n; j++) total += num[j];
					totals[i] = total;
					double[] row = P[i];
					for (int d = 0; d < no_dims; d++) {
						double y = Y[i*no_dims + d];
						double attraction = 0.0;
						double repulsion = 0.0;
						for (int j = 0; j < n; j++) {
							double force = num[j] * (y - Y[j*no_dims + d]);
							attraction += row[j] * force;
							repulsion += num[j] * force;
						}
						dY[i*no_dims + d] = attraction;
						repulsions[i*no_dims + d] = repulsion;
					}
				}
			});
			// Always add these in the same order, so the result doesn't depend on the threads
			double total = 0.0;
			for (double value: totals) total += value;
			for (int i = 0; i < dY.length; i++)
				dY[i] = combine(dY[i], repulsions[i], exaggeration, total);
		};
	}
}
