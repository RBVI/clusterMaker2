package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.dimensionalityReduction.umapLocal;

import java.util.Arrays;
import java.util.Random;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.stream.IntStream;

/**
 * Uniform Manifold Approximation and Projection (UMAP).
 *
 * See: McInnes L, Healy J, Melville J (2018). UMAP: Uniform Manifold Approximation and Projection for 
 * Dimension Reduction. arXiv:1802.03426
 *
 * This finds the exact nearest neighbors, and starts from the first two principal components (so the same
 * data and seed always give the same result).  It doesn't depend on Cytoscape.
 */
public class RunUMAP {
	public enum Metric {
		EUCLIDEAN("euclidean"), MANHATTAN("manhattan"), CHEBYSHEV("chebyshev"), 
		COSINE("cosine"), CORRELATION("correlation");

		private final String name;
		Metric(String name) { this.name = name; }
		@Override public String toString() { return name; }

		double distance(double[] a, double[] b) {
			double result = 0.0;
			switch (this) {
			case MANHATTAN:
				for (int i = 0; i < a.length; i++) result += Math.abs(a[i]-b[i]);
				return result;
			case CHEBYSHEV:
				for (int i = 0; i < a.length; i++) result = Math.max(result, Math.abs(a[i]-b[i]));
				return result;
			case EUCLIDEAN:
				for (int i = 0; i < a.length; i++) result += (a[i]-b[i])*(a[i]-b[i]);
				return Math.sqrt(result);
			default:
				// The rows already have a length of 1 (or 0)
				for (int i = 0; i < a.length; i++) result += a[i]*b[i];
				return Math.max(0.0, 1.0 - result);
			}
		}
	}

	private static final int DIMENSIONS = 2;
	private static final int NEGATIVE_SAMPLES = 5;
	private static final double MAX_GRADIENT = 4.0;

	private final double[][] data;
	private final int neighbors;
	private final double minDist;
	private final Metric metric;
	private final int epochs;
	private final Random random;
	private final BooleanSupplier cancelled;
	private final DoubleConsumer progress;

	/**
	 * @param data one row for each point, without any missing values
	 * @param neighbors including the point itself
	 * @param epochs 0 to choose it based on the number of points
	 */
	public RunUMAP(double[][] data, int neighbors, double minDist, Metric metric, int epochs, long seed,
	               BooleanSupplier cancelled, DoubleConsumer progress) {
		this.data = metric == Metric.COSINE || metric == Metric.CORRELATION ? 
			normalizeRows(data, metric == Metric.CORRELATION) : data;
		this.neighbors = Math.min(neighbors, data.length);
		this.minDist = minDist;
		this.metric = metric;
		this.epochs = epochs > 0 ? epochs : data.length <= 10000 ? 500 : 200;
		random = new Random(seed);
		this.cancelled = cancelled;
		this.progress = progress;
	}

	/**
	 * @return the coordinates of each point, or null if it was cancelled
	 */
	public double[][] run() {
		int n = data.length;
		if (n < 3)
			throw new IllegalArgumentException("UMAP needs at least 3 nodes");
		int[][] indices = new int[n][];
		double[][] weights = new double[n][];
		IntStream.range(0, n).parallel().forEach(i -> {
			if (cancelled.getAsBoolean()) return;
			double[] distances = new double[neighbors-1];
			indices[i] = findNeighbors(i, distances);
			weights[i] = getMemberships(distances, neighbors);
		});
		if (cancelled.getAsBoolean()) return null;
		progress.accept(0.1);

		Edges edges = combine(indices, weights);
		double[] y = getInitialLayout();
		double[] ab = fitCurve(minDist);
		if (!optimize(y, edges, ab[0], ab[1])) return null;

		double[][] result = new double[n][];
		for (int i = 0; i < n; i++)
			result[i] = Arrays.copyOfRange(y, i*DIMENSIONS, (i+1)*DIMENSIONS);
		return result;
	}

	/**
	 * Find the other points that are closest to a point
	 * @param distances set to the distances, in order
	 */
	private int[] findNeighbors(int point, double[] distances) {
		int[] result = new int[distances.length];
		int count = 0;
		for (int i = 0; i < data.length; i++) {
			if (i == point) continue;
			double distance = metric.distance(data[point], data[i]);
			if (count == result.length && (count == 0 || distance >= distances[count-1])) continue;
			int j = count < result.length ? count++ : count-1;
			for (; j > 0 && distances[j-1] > distance; j--) {
				distances[j] = distances[j-1];
				result[j] = result[j-1];
			}
			distances[j] = distance;
			result[j] = i;
		}
		return result;
	}

	/**
	 * Get how strongly a point is connected to its neighbors.  The closest one is always 1, and the total is
	 * log2(k), so this is relative to the density around the point.
	 */
	static double[] getMemberships(double[] distances, int k) {
		double target = Math.log(k) / Math.log(2);
		double closest = 0.0;
		double mean = 0.0;
		for (double distance: distances) {
			if (closest == 0.0) closest = distance;
			mean += distance / k;
		}
		double low = 0.0;
		double high = Double.POSITIVE_INFINITY;
		double sigma = 1.0;
		for (int i = 0; i < 64; i++) {
			double sum = 0.0;
			for (double distance: distances)
				sum += distance > closest ? Math.exp(-(distance-closest)/sigma) : 1.0;
			if (Math.abs(sum-target) < 1e-5) break;
			if (sum > target) {
				high = sigma;
				sigma = (low+high) / 2;
			} else {
				low = sigma;
				sigma = Double.isInfinite(high) ? sigma*2 : (low+high) / 2;
			}
		}
		sigma = Math.max(sigma, 1e-3*mean);

		double[] result = new double[distances.length];
		for (int i = 0; i < result.length; i++)
			result[i] = distances[i] <= closest || sigma == 0.0 ? 1.0 : Math.exp(-(distances[i]-closest)/sigma);
		return result;
	}

	/** Edges in both directions, in order of the first point */
	static class Edges {
		int count = 0;
		int[] from;
		int[] to;
		double[] weights;

		void add(int i, int j, double weight) {
			if (count == from.length) {
				int size = 2*count + 16;
				from = Arrays.copyOf(from, size);
				to = Arrays.copyOf(to, size);
				weights = Arrays.copyOf(weights, size);
			}
			from[count] = i;
			to[count] = j;
			weights[count++] = weight;
		}
	}

	/** Two points are connected if either of them is connected to the other: a + b - ab */
	static Edges combine(int[][] indices, double[][] weights) {
		int n = indices.length;
		// The points that have each point as a neighbor
		int[] starts = new int[n+1];
		for (int[] row: indices)
			for (int j: row) starts[j+1]++;
		for (int i = 0; i < n; i++) starts[i+1] += starts[i];
		int[] next = Arrays.copyOf(starts, n);
		int[] others = new int[starts[n]];
		double[] otherWeights = new double[starts[n]];
		for (int i = 0; i < n; i++) {
			for (int k = 0; k < indices[i].length; k++) {
				others[next[indices[i][k]]] = i;
				otherWeights[next[indices[i][k]]++] = weights[i][k];
			}
		}

		Edges edges = new Edges();
		edges.from = new int[starts[n]*3/2 + 1];
		edges.to = new int[edges.from.length];
		edges.weights = new double[edges.from.length];
		double[] reverse = new double[n];
		boolean[] isNeighbor = new boolean[n];
		for (int i = 0; i < n; i++) {
			for (int k = starts[i]; k < starts[i+1]; k++) reverse[others[k]] = otherWeights[k];
			for (int k = 0; k < indices[i].length; k++) {
				int j = indices[i][k];
				isNeighbor[j] = true;
				edges.add(i, j, weights[i][k] + reverse[j] - weights[i][k]*reverse[j]);
			}
			for (int k = starts[i]; k < starts[i+1]; k++)
				if (!isNeighbor[others[k]]) edges.add(i, others[k], otherWeights[k]);
			for (int k = starts[i]; k < starts[i+1]; k++) reverse[others[k]] = 0.0;
			for (int j: indices[i]) isNeighbor[j] = false;
		}
		return edges;
	}

	/** Use the principal components, with a little noise so that identical points can separate */
	private double[] getInitialLayout() {
		int n = data.length;
		int columns = data[0].length;
		double[] means = new double[columns];
		for (double[] row: data)
			for (int j = 0; j < columns; j++) means[j] += row[j] / n;

		double[][] components = new double[DIMENSIONS][];
		double[] y = new double[n*DIMENSIONS];
		double max = 0.0;
		for (int c = 0; c < DIMENSIONS && c < columns; c++) {
			double[] v = new double[columns];
			for (int j = 0; j < columns; j++) v[j] = random.nextGaussian();
			double[] scores = new double[n];
			for (int i = 0; i < 100; i++) {
				// Multiply by the covariance matrix
				removeComponents(v, components, c);
				if (normalize(v) == 0.0) break;
				double[] current = v;
				IntStream.range(0, n).parallel().forEach(row -> {
					double sum = 0.0;
					for (int j = 0; j < columns; j++) sum += (data[row][j]-means[j]) * current[j];
					scores[row] = sum;
				});
				double[] product = new double[columns];
				for (int row = 0; row < n; row++)
					for (int j = 0; j < columns; j++) product[j] += scores[row] * (data[row][j]-means[j]);
				double[] previous = v.clone();
				v = product;
				removeComponents(v, components, c);
				if (normalize(v) == 0.0) break;
				double same = 0.0;
				for (int j = 0; j < columns; j++) same += v[j]*previous[j];
				if (1.0-Math.abs(same) < 1e-10) break;
			}
			components[c] = v;
			for (int i = 0; i < n; i++) {
				y[i*DIMENSIONS+c] = scores[i];
				max = Math.max(max, Math.abs(scores[i]));
			}
		}
		for (int i = 0; i < y.length; i++)
			y[i] = (max > 0.0 ? y[i]*10.0/max : 0.0) + 1e-4*random.nextGaussian();
		return y;
	}

	private static void removeComponents(double[] v, double[][] components, int count) {
		for (int c = 0; c < count; c++) {
			double product = 0.0;
			for (int j = 0; j < v.length; j++) product += v[j]*components[c][j];
			for (int j = 0; j < v.length; j++) v[j] -= product*components[c][j];
		}
	}

	private static double normalize(double[] v) {
		double length = 0.0;
		for (double value: v) length += value*value;
		length = Math.sqrt(length);
		if (length < 1e-100) return 0.0;
		for (int j = 0; j < v.length; j++) v[j] /= length;
		return length;
	}

	/** Make all of the rows have a length of 1, so the product of two of them is the similarity */
	private static double[][] normalizeRows(double[][] data, boolean center) {
		double[][] result = new double[data.length][];
		for (int i = 0; i < data.length; i++) {
			result[i] = data[i].clone();
			if (center) {
				double mean = 0.0;
				for (double value: data[i]) mean += value / data[i].length;
				for (int j = 0; j < data[i].length; j++) result[i][j] -= mean;
			}
			normalize(result[i]);
		}
		return result;
	}

	/**
	 * Find a and b so that 1/(1 + a*x^(2b)) is close to 1 when x is less than minDist, and then
	 * exp(-(x-minDist)), by using the Levenberg-Marquardt algorithm
	 */
	static double[] fitCurve(double minDist) {
		double a = 1.0;
		double b = 1.0;
		double damping = 1e-3;
		double error = curveError(a, b, minDist);
		for (int i = 0; i < 500 && damping < 1e12; i++) {
			double aa = 0, ab = 0, bb = 0, ga = 0, gb = 0;
			for (int k = 1; k < 300; k++) {
				double x = 3.0*k/299;
				double power = Math.pow(x, 2*b);
				double value = 1 / (1 + a*power);
				double residual = curveTarget(x, minDist) - value;
				double da = -power*value*value;
				double db = -2*a*Math.log(x)*power*value*value;
				aa += da*da;
				ab += da*db;
				bb += db*db;
				ga += da*residual;
				gb += db*residual;
			}
			double m = aa*(1+damping);
			double q = bb*(1+damping);
			double determinant = m*q - ab*ab;
			double nextA = a + (q*ga - ab*gb)/determinant;
			double nextB = b + (m*gb - ab*ga)/determinant;
			double nextError = nextA > 0 && nextB > 0 ? curveError(nextA, nextB, minDist) : Double.POSITIVE_INFINITY;
			if (nextError < error) {
				boolean done = error-nextError < 1e-14*error;
				a = nextA;
				b = nextB;
				error = nextError;
				damping /= 10;
				if (done) break;
			} else {
				damping *= 10;
			}
		}
		return new double[] {a, b};
	}

	private static double curveTarget(double x, double minDist) {
		return x < minDist ? 1.0 : Math.exp(-(x-minDist));
	}

	private static double curveError(double a, double b, double minDist) {
		double error = 0.0;
		for (int k = 1; k < 300; k++) {
			double x = 3.0*k/299;
			double residual = curveTarget(x, minDist) - 1/(1 + a*Math.pow(x, 2*b));
			error += residual*residual;
		}
		return error;
	}

	/**
	 * Move connected points together, and random points apart.
	 * This isn't done in parallel, because the result would be different every time.
	 */
	private boolean optimize(double[] y, Edges edges, double a, double b) {
		int n = data.length;
		double maxWeight = 0.0;
		for (int i = 0; i < edges.count; i++) maxWeight = Math.max(maxWeight, edges.weights[i]);
		// Use each edge every this many epochs
		double[] interval = new double[edges.count];
		double[] next = new double[edges.count];
		for (int i = 0; i < edges.count; i++) {
			interval[i] = maxWeight / edges.weights[i];
			next[i] = interval[i];
		}

		for (int epoch = 0; epoch < epochs; epoch++) {
			if (cancelled.getAsBoolean()) return false;
			double rate = 1.0 - (double)epoch/epochs;
			for (int e = 0; e < edges.count; e++) {
				if (next[e] > epoch) continue;
				next[e] += interval[e];
				int i = edges.from[e]*DIMENSIONS;
				int j = edges.to[e]*DIMENSIONS;
				double dx = y[i] - y[j];
				double dy = y[i+1] - y[j+1];
				double distance = dx*dx + dy*dy;
				if (distance > 0.0) {
					double power = Math.pow(distance, b);
					double gradient = -2*a*b*power / (distance*(1 + a*power));
					double moveX = rate*clip(gradient*dx);
					double moveY = rate*clip(gradient*dy);
					y[i] += moveX;
					y[i+1] += moveY;
					y[j] -= moveX;
					y[j+1] -= moveY;
				}
				for (int s = 0; s < NEGATIVE_SAMPLES; s++) {
					int k = random.nextInt(n)*DIMENSIONS;
					if (k == i) continue;
					dx = y[i] - y[k];
					dy = y[i+1] - y[k+1];
					distance = dx*dx + dy*dy;
					if (distance == 0.0) continue;
					double gradient = 2*b / ((0.001+distance) * (1 + a*Math.pow(distance, b)));
					y[i] += rate*clip(gradient*dx);
					y[i+1] += rate*clip(gradient*dy);
				}
			}
			progress.accept(0.1 + 0.9*(epoch+1)/epochs);
		}
		return true;
	}

	private static double clip(double value) {
		return Math.max(-MAX_GRADIENT, Math.min(MAX_GRADIENT, value));
	}
}
