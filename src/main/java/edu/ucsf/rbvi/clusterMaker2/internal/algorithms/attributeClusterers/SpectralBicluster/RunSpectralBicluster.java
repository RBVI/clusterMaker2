package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.SpectralBicluster;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.work.TaskMonitor;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BiclusterUtils;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;

/**
 * Spectral biclustering (Kluger, Basri, Chang and Gerstein, "Spectral biclustering of microarray
 * data: coclustering genes and conditions", Genome Research 13:703-716, 2003), following
 * scikit-learn's SpectralBiclustering.
 *
 * The data is normalized so that a checkerboard structure shows up in its singular vectors:
 * <ul>
 * <li>bistochastic: rows and columns are scaled repeatedly until every row has the same sum and
 * every column has the same sum (the default);</li>
 * <li>scale: rows and columns are scaled once;</li>
 * <li>log: the log of the data, with the row, column and overall means removed.</li>
 * </ul>
 * The data is shifted first so that its smallest value is 0 (1 for log).  The first singular
 * vectors of the normalized data are computed, skipping the first pair unless the normalization
 * is log, because scaling makes that pair constant.  Of those, the vectors that are closest to
 * being piecewise constant (fit best by k-means with as many clusters as wanted) are kept.  The
 * rows are then projected onto the kept column vectors and clustered by k-means, and the columns
 * onto the kept row vectors.  Every row cluster and column cluster together form a bicluster, so
 * the biclusters make a checkerboard: each row and column is in exactly one row or column cluster.
 *
 * Missing values are filled with their row's mean.  Random choices use a fixed seed, so the
 * results are the same each time.
 */
public class RunSpectralBicluster {
	public static final String BISTOCHASTIC = "bistochastic";
	public static final String SCALE = "scale";
	public static final String LOG = "log";

	static final long SEED = 1;
	static final int KMEANS_INIT = 10;
	static final int KMEANS_ITERATIONS = 300;
	static final double KMEANS_TOLERANCE = 1e-4;
	static final int BISTOCHASTIC_ITERATIONS = 1000;
	static final double BISTOCHASTIC_TOLERANCE = 1e-5;
	static final int SVD_ITERATIONS = 300;
	static final int SVD_OVERSAMPLE = 10;

	protected CyNetwork network;
	protected String[] weightAttributes;
	protected CyMatrix matrix;
	protected CyMatrix biclusterMatrix;
	protected int[] rowClusters;
	protected int[] colClusters;
	protected TaskMonitor monitor;
	protected boolean ignoreMissing = true;
	protected boolean selectedOnly = false;
	int nRowClusters;
	int nColClusters;
	int nComponents;
	int nBest;
	String method;
	private volatile boolean cancelled = false;

	int[] rowLabels;
	int[] colLabels;
	protected Map<Integer,List<Integer>> clusterRows;
	protected Map<Integer,List<Integer>> clusterCols;
	protected Map<Integer,List<Long>> clusterNodes;
	protected Map<Integer,List<String>> clusterAttrs;

	public CyMatrix getMatrix() { return matrix; }
	/** The data with its rows grouped by row cluster and its columns by column cluster */
	public CyMatrix getBiclusterMatrix() { return biclusterMatrix; }
	/** The row cluster (from 1) of each row of the bicluster matrix */
	public int[] getRowClustersArray() { return rowClusters; }
	/** The column cluster (from 1) of each column of the bicluster matrix */
	public int[] getColClustersArray() { return colClusters; }
	/** The row cluster (from 0) of each row of the data */
	public int[] getRowLabels() { return rowLabels; }
	/** The column cluster (from 0) of each column of the data */
	public int[] getColumnLabels() { return colLabels; }
	public Map<Integer, List<Integer>> getClusterRows() { return clusterRows; }
	public Map<Integer, List<Integer>> getClusterCols() { return clusterCols; }
	public Map<Integer, List<Long>> getClusterNodes() { return clusterNodes; }
	public Map<Integer, List<String>> getClusterAttrs() { return clusterAttrs; }
	public void cancel() { cancelled = true; }

	public RunSpectralBicluster(CyNetwork network, String weightAttributes[],
	                            TaskMonitor monitor, SpectralBiclusterContext context) {
		this.network = network;
		this.weightAttributes = weightAttributes;
		this.monitor = monitor;
		this.selectedOnly = context.selectedOnly;
		this.nRowClusters = context.nRowClusters;
		this.nColClusters = context.nColClusters;
		this.nComponents = context.nComponents;
		this.nBest = context.nBest;
		this.method = context.method.getSelectedValue();
	}

	public Integer[] cluster(boolean transpose) {
		matrix = CyMatrixFactory.makeSmallMatrix(network, weightAttributes, selectedOnly, ignoreMissing, transpose, false);
		int nRows = matrix.nRows();
		int nCols = matrix.nColumns();
		if (nRowClusters < 1 || nColClusters < 1 || nRowClusters > nRows || nColClusters > nCols) {
			error("The numbers of row and column clusters must be between 1 and the numbers of rows ("+
			      nRows+") and columns ("+nCols+")");
			return null;
		}
		if (nComponents < 1 || nBest < 1 || nBest > nComponents) {
			error("The number of singular vectors to keep must be between 1 and the number to compute");
			return null;
		}
		int discard = LOG.equals(method) ? 0 : 1;
		if (nComponents + discard > Math.min(nRows, nCols)) {
			int components = Math.min(nRows, nCols) - discard;
			if (components < 1) {
				error("There are too few rows or columns for spectral biclustering");
				return null;
			}
			monitor.showMessage(TaskMonitor.Level.WARN, "Only "+components+" singular vectors can be computed for "+
			                    nRows+" rows and "+nCols+" columns");
			nComponents = components;
			nBest = Math.min(nBest, nComponents);
		}

		double[][] data = fillMissing(BiclusterUtils.getData(matrix));

		monitor.setStatusMessage("Normalizing the data");
		double[][] normalized = normalize(data, method);
		if (cancelled) return null;

		monitor.setStatusMessage("Computing singular vectors");
		double[][][] uv = singularVectors(normalized, nComponents + discard, SEED);
		if (uv == null || cancelled) return null;
		double[][] u = Arrays.copyOfRange(uv[0], discard, uv[0].length);
		double[][] v = Arrays.copyOfRange(uv[1], discard, uv[1].length);

		monitor.setStatusMessage("Clustering rows and columns");
		Random random = new Random(SEED);
		double[][] bestU = bestPiecewise(u, nBest, nRowClusters, random);
		double[][] bestV = bestPiecewise(v, nBest, nColClusters, random);
		rowLabels = kmeans(project(data, bestV, false), nRowClusters, random).labels;
		colLabels = kmeans(project(data, bestU, true), nColClusters, random).labels;
		if (cancelled) return null;
		return makeResults();
	}

	private void error(String message) {
		monitor.showMessage(TaskMonitor.Level.ERROR, message);
	}

	/** Replace missing values with their row's mean, or the overall mean if the row has none */
	static double[][] fillMissing(double[][] data) {
		double total = 0;
		int count = 0;
		for (double[] row: data)
			for (double value: row)
				if (!Double.isNaN(value)) { total += value; count++; }
		double overall = count > 0 ? total/count : 0;
		for (double[] row: data) {
			double sum = 0;
			int n = 0;
			for (double value: row)
				if (!Double.isNaN(value)) { sum += value; n++; }
			double mean = n > 0 ? sum/n : overall;
			for (int j = 0; j < row.length; j++)
				if (Double.isNaN(row[j])) row[j] = mean;
		}
		return data;
	}

	static double[][] normalize(double[][] data, String method) {
		if (LOG.equals(method))
			return logNormalize(data);
		double[][] x = shift(data, 0);
		if (SCALE.equals(method))
			return scale(x);
		// Bistochastic: scale until the rows have equal sums and the columns have equal sums
		for (int iteration = 0; iteration < BISTOCHASTIC_ITERATIONS; iteration++) {
			double[][] scaled = scale(x);
			double distance = 0;
			for (int i = 0; i < x.length; i++)
				for (int j = 0; j < x[i].length; j++) {
					double d = x[i][j] - scaled[i][j];
					distance += d*d;
				}
			x = scaled;
			if (Math.sqrt(distance) < BISTOCHASTIC_TOLERANCE) break;
		}
		return x;
	}

	/** A copy of the data, shifted so that its smallest value is at least minimum */
	static double[][] shift(double[][] data, double minimum) {
		double min = Double.POSITIVE_INFINITY;
		for (double[] row: data)
			for (double value: row)
				min = Math.min(min, value);
		double offset = min < minimum ? minimum - min : 0;
		double[][] x = new double[data.length][];
		for (int i = 0; i < data.length; i++) {
			x[i] = new double[data[i].length];
			for (int j = 0; j < data[i].length; j++)
				x[i][j] = data[i][j] + offset;
		}
		return x;
	}

	/** Divide each value by the square roots of its row's sum and its column's sum */
	static double[][] scale(double[][] x) {
		int n = x.length, m = x[0].length;
		double[] rowFactor = new double[n];
		double[] colFactor = new double[m];
		for (int i = 0; i < n; i++)
			for (int j = 0; j < m; j++) {
				rowFactor[i] += x[i][j];
				colFactor[j] += x[i][j];
			}
		// A row or column that sums to 0 is all 0, and stays so
		for (int i = 0; i < n; i++) rowFactor[i] = rowFactor[i] > 0 ? 1/Math.sqrt(rowFactor[i]) : 0;
		for (int j = 0; j < m; j++) colFactor[j] = colFactor[j] > 0 ? 1/Math.sqrt(colFactor[j]) : 0;
		double[][] scaled = new double[n][m];
		for (int i = 0; i < n; i++)
			for (int j = 0; j < m; j++)
				scaled[i][j] = rowFactor[i]*x[i][j]*colFactor[j];
		return scaled;
	}

	static double[][] logNormalize(double[][] data) {
		double[][] l = shift(data, 1);
		int n = l.length, m = l[0].length;
		double[] rowMean = new double[n];
		double[] colMean = new double[m];
		double mean = 0;
		for (int i = 0; i < n; i++)
			for (int j = 0; j < m; j++) {
				l[i][j] = Math.log(l[i][j]);
				rowMean[i] += l[i][j];
				colMean[j] += l[i][j];
				mean += l[i][j];
			}
		for (int i = 0; i < n; i++) rowMean[i] /= m;
		for (int j = 0; j < m; j++) colMean[j] /= n;
		mean /= n*m;
		for (int i = 0; i < n; i++)
			for (int j = 0; j < m; j++)
				l[i][j] = l[i][j] - rowMean[i] - colMean[j] + mean;
		return l;
	}

	/**
	 * The first k left and right singular vectors of a, as {u, v}, where u[c] is the c'th left
	 * vector (one value per row) and v[c] the c'th right vector (one value per column), in
	 * order of decreasing singular value.  This uses subspace iteration on the smaller side,
	 * with a few extra vectors so that the first k converge quickly, then finishes with an
	 * exact singular value decomposition of the small projected matrix.
	 */
	static double[][][] singularVectors(double[][] a, int k, long seed) {
		int n = a.length, m = a[0].length;
		boolean transposed = n < m;
		double[][] x = transposed ? transpose(a) : a;
		if (transposed) { int t = n; n = m; m = t; }
		// Now x is n x m with n >= m; iterate in the m-dimensional column space
		int l = Math.min(k + SVD_OVERSAMPLE, m);
		Random random = new Random(seed);
		double[][] q = new double[l][m];
		for (double[] vector: q)
			for (int j = 0; j < m; j++)
				vector[j] = random.nextGaussian();
		orthonormalize(q);

		double[][] previous = null;
		double[][] w = multiply(x, q);                     // l vectors of length n: x q
		for (int iteration = 0; iteration < SVD_ITERATIONS; iteration++) {
			// The eigenvectors of the small matrix (x q)^T (x q) turn q into the current estimates
			// of the right singular vectors
			double[][] right = combine(q, eigenvectors(gram(w)), k);
			if (previous != null && converged(previous, right))
				break;
			previous = right;
			q = multiplyTransposed(x, w);                  // l vectors of length m: x^T x q
			orthonormalize(q);
			w = multiply(x, q);
		}
		// Finish with an accurate decomposition of x q = U S J^T
		double[][][] svd = smallSvd(w);
		double[][] right = combine(q, svd[2], k);
		double[][] left = Arrays.copyOf(svd[0], k);
		return transposed ? new double[][][] {right, left} : new double[][][] {left, right};
	}

	/** Whether each vector has changed direction by less than about 1e-4 radians */
	private static boolean converged(double[][] previous, double[][] current) {
		for (int c = 0; c < current.length; c++) {
			double dot = 0, norm = 0;
			for (int j = 0; j < current[c].length; j++) {
				dot += previous[c][j]*current[c][j];
				norm += current[c][j]*current[c][j];
			}
			if (1 - Math.abs(dot)/Math.sqrt(norm) > 5e-9)
				return false;
		}
		return true;
	}

	/** The l x l matrix of dot products of the vectors, in parallel over the pairs */
	static double[][] gram(double[][] vectors) {
		int l = vectors.length;
		double[][] g = new double[l][l];
		IntStream.range(0, l).parallel().forEach(a -> {
			for (int b = a; b < l; b++)
				g[a][b] = dot(vectors[a], vectors[b]);
		});
		for (int a = 0; a < l; a++)
			for (int b = 0; b < a; b++)
				g[a][b] = g[b][a];
		return g;
	}

	/**
	 * The eigenvectors of a small symmetric matrix, by cyclic Jacobi rotations, as the columns
	 * of the result, in order of decreasing eigenvalue.
	 */
	static double[][] eigenvectors(double[][] matrix) {
		int l = matrix.length;
		double[][] a = new double[l][];
		for (int i = 0; i < l; i++) a[i] = matrix[i].clone();
		double[][] v = new double[l][l];
		for (int i = 0; i < l; i++) v[i][i] = 1;
		for (int sweep = 0; sweep < 100; sweep++) {
			double off = 0, total = 0;
			for (int p = 0; p < l; p++)
				for (int q = 0; q < l; q++) {
					total += a[p][q]*a[p][q];
					if (p != q) off += a[p][q]*a[p][q];
				}
			if (off <= 1e-30*total) break;
			for (int p = 0; p < l - 1; p++) {
				for (int q = p + 1; q < l; q++) {
					if (a[p][q] == 0) continue;
					double theta = (a[q][q] - a[p][p])/(2*a[p][q]);
					double t = (theta >= 0 ? 1 : -1)/(Math.abs(theta) + Math.sqrt(theta*theta + 1));
					double c = 1/Math.sqrt(t*t + 1), s = t*c;
					for (int k = 0; k < l; k++) {         // Columns p and q
						double akp = a[k][p], akq = a[k][q];
						a[k][p] = c*akp - s*akq;
						a[k][q] = s*akp + c*akq;
					}
					for (int k = 0; k < l; k++) {         // Rows p and q
						double apk = a[p][k], aqk = a[q][k];
						a[p][k] = c*apk - s*aqk;
						a[q][k] = s*apk + c*aqk;
					}
					for (int k = 0; k < l; k++) {
						double vkp = v[k][p], vkq = v[k][q];
						v[k][p] = c*vkp - s*vkq;
						v[k][q] = s*vkp + c*vkq;
					}
				}
			}
		}
		Integer[] order = new Integer[l];
		for (int i = 0; i < l; i++) order[i] = i;
		Arrays.sort(order, (x, y) -> Double.compare(a[y][y], a[x][x]));
		double[][] sorted = new double[l][l];
		for (int i = 0; i < l; i++)
			for (int c = 0; c < l; c++)
				sorted[i][c] = v[i][order[c]];
		return sorted;
	}

	static double[][] transpose(double[][] a) {
		double[][] t = new double[a[0].length][a.length];
		for (int i = 0; i < a.length; i++)
			for (int j = 0; j < a[i].length; j++)
				t[j][i] = a[i][j];
		return t;
	}

	/** x (n x m) times each of the vectors (length m), in parallel over the rows */
	static double[][] multiply(double[][] x, double[][] vectors) {
		int n = x.length, l = vectors.length;
		double[][] result = new double[l][n];
		IntStream.range(0, n).parallel().forEach(i -> {
			double[] row = x[i];
			for (int c = 0; c < l; c++) {
				double[] vector = vectors[c];
				double sum = 0;
				for (int j = 0; j < row.length; j++)
					sum += row[j]*vector[j];
				result[c][i] = sum;
			}
		});
		return result;
	}

	/** x^T (m x n) times each of the vectors (length n), in parallel over the vectors */
	static double[][] multiplyTransposed(double[][] x, double[][] vectors) {
		int m = x[0].length, l = vectors.length;
		double[][] result = new double[l][m];
		IntStream.range(0, l).parallel().forEach(c -> {
			double[] vector = vectors[c];
			double[] sum = result[c];
			for (int i = 0; i < x.length; i++) {
				double value = vector[i];
				double[] row = x[i];
				for (int j = 0; j < m; j++)
					sum[j] += row[j]*value;
			}
		});
		return result;
	}

	/** Modified Gram-Schmidt, twice for accuracy; a vector that vanishes is replaced by a unit vector */
	static void orthonormalize(double[][] vectors) {
		int replacement = 0;
		for (int pass = 0; pass < 2; pass++) {
			for (int c = 0; c < vectors.length; c++) {
				double[] v = vectors[c];
				for (int p = 0; p < c; p++) {
					double dot = dot(vectors[p], v);
					for (int j = 0; j < v.length; j++) v[j] -= dot*vectors[p][j];
				}
				double norm = Math.sqrt(dot(v, v));
				if (norm < 1e-300) {
					Arrays.fill(v, 0);
					v[replacement++ % v.length] = 1;
					c--;     // Orthogonalize the replacement against the earlier vectors
					continue;
				}
				for (int j = 0; j < v.length; j++) v[j] /= norm;
			}
		}
	}

	static double dot(double[] a, double[] b) {
		double sum = 0;
		for (int i = 0; i < a.length; i++) sum += a[i]*b[i];
		return sum;
	}

	/** The first k combinations of basis vectors, the c'th weighted by column c of coefficients */
	static double[][] combine(double[][] basis, double[][] coefficients, int k) {
		double[][] result = new double[k][basis[0].length];
		for (int c = 0; c < k; c++)
			for (int b = 0; b < basis.length; b++) {
				double weight = coefficients[b][c];
				for (int j = 0; j < result[c].length; j++)
					result[c][j] += weight*basis[b][j];
			}
		return result;
	}

	/**
	 * Singular value decomposition of the matrix whose columns are the l given vectors (each of
	 * length n), by one-sided Jacobi rotations.  Returns {U, S, J}: U[c] is the c'th left
	 * singular vector, S[0][c] the c'th singular value, and J (l x l) the right singular vectors
	 * as its columns, sorted by decreasing singular value.
	 */
	static double[][][] smallSvd(double[][] columns) {
		int l = columns.length;
		double[][] u = new double[l][];
		for (int c = 0; c < l; c++) u[c] = columns[c].clone();
		double[][] j = new double[l][l];
		for (int c = 0; c < l; c++) j[c][c] = 1;
		for (int sweep = 0; sweep < 60; sweep++) {
			boolean rotated = false;
			for (int p = 0; p < l - 1; p++) {
				for (int q = p + 1; q < l; q++) {
					double alpha = dot(u[p], u[p]), beta = dot(u[q], u[q]), gamma = dot(u[p], u[q]);
					if (Math.abs(gamma) <= 1e-15*Math.sqrt(alpha*beta) || gamma == 0) continue;
					rotated = true;
					double zeta = (beta - alpha)/(2*gamma);
					double t = Math.signum(zeta)/(Math.abs(zeta) + Math.sqrt(1 + zeta*zeta));
					if (zeta == 0) t = 1;
					double cos = 1/Math.sqrt(1 + t*t), sin = cos*t;
					rotate(u[p], u[q], cos, sin);
					rotate(j[p], j[q], cos, sin);
				}
			}
			if (!rotated) break;
		}
		double[] s = new double[l];
		for (int c = 0; c < l; c++) s[c] = Math.sqrt(dot(u[c], u[c]));
		Integer[] order = new Integer[l];
		for (int c = 0; c < l; c++) order[c] = c;
		Arrays.sort(order, (a, b) -> Double.compare(s[b], s[a]));
		double[][] left = new double[l][];
		double[][] values = new double[1][l];
		double[][] right = new double[l][l];
		for (int c = 0; c < l; c++) {
			int from = order[c];
			values[0][c] = s[from];
			left[c] = u[from].clone();
			if (s[from] > 0)
				for (int i = 0; i < left[c].length; i++) left[c][i] /= s[from];
			// j[from] holds the from'th rotated basis column, as a row: column c of right
			for (int b = 0; b < l; b++) right[b][c] = j[from][b];
		}
		return new double[][][] {left, values, right};
	}

	private static void rotate(double[] a, double[] b, double cos, double sin) {
		for (int i = 0; i < a.length; i++) {
			double x = a[i], y = b[i];
			a[i] = cos*x - sin*y;
			b[i] = sin*x + cos*y;
		}
	}

	/** The nBest vectors that k-means with k clusters fits best by piecewise constant values */
	static double[][] bestPiecewise(double[][] vectors, int nBest, int k, Random random) {
		double[] distance = new double[vectors.length];
		for (int c = 0; c < vectors.length; c++) {
			double[][] points = new double[vectors[c].length][1];
			for (int i = 0; i < points.length; i++) points[i][0] = vectors[c][i];
			KMeansResult result = kmeans(points, k, random);
			double sum = 0;
			for (int i = 0; i < points.length; i++) {
				double d = points[i][0] - result.centers[result.labels[i]][0];
				sum += d*d;
			}
			distance[c] = Math.sqrt(sum);
		}
		Integer[] order = new Integer[vectors.length];
		for (int c = 0; c < order.length; c++) order[c] = c;
		Arrays.sort(order, (a, b) -> Double.compare(distance[a], distance[b]));   // Stable for ties
		double[][] best = new double[nBest][];
		for (int c = 0; c < nBest; c++) best[c] = vectors[order[c]];
		return best;
	}

	/** Each row (or each column, if columns is true) of data projected onto the vectors */
	static double[][] project(double[][] data, double[][] vectors, boolean columns) {
		int n = columns ? data[0].length : data.length;
		double[][] projected = new double[n][vectors.length];
		for (int i = 0; i < data.length; i++)
			for (int j = 0; j < data[i].length; j++) {
				double value = data[i][j];
				if (columns) {
					for (int c = 0; c < vectors.length; c++) projected[j][c] += value*vectors[c][i];
				} else {
					for (int c = 0; c < vectors.length; c++) projected[i][c] += value*vectors[c][j];
				}
			}
		return projected;
	}

	static class KMeansResult {
		int[] labels;
		double[][] centers;
		double inertia;
	}

	/**
	 * k-means with k-means++ starts: the best of KMEANS_INIT runs of Lloyd's algorithm.  An
	 * empty cluster is moved to the point farthest from its center.  The clusters are then
	 * numbered in order of their centers' first coordinates, so the numbering doesn't depend
	 * on the random starts.
	 */
	static KMeansResult kmeans(double[][] points, int k, Random random) {
		int n = points.length, d = points[0].length;
		// Stop when the centers move less than a small fraction of the data's variance
		double variance = 0;
		for (int c = 0; c < d; c++) {
			double mean = 0, square = 0;
			for (double[] p: points) { mean += p[c]; square += p[c]*p[c]; }
			mean /= n;
			variance += square/n - mean*mean;
		}
		double tolerance = KMEANS_TOLERANCE*Math.max(variance/d, 0);
		KMeansResult best = null;
		for (int run = 0; run < KMEANS_INIT; run++) {
			double[][] centers = kmeansPlusPlus(points, k, random);
			int[] labels = new int[n];
			double inertia = 0;
			for (int iteration = 0; iteration < KMEANS_ITERATIONS; iteration++) {
				inertia = assign(points, centers, labels);
				double[][] updated = new double[k][d];
				int[] counts = new int[k];
				for (int i = 0; i < n; i++) {
					counts[labels[i]]++;
					for (int c = 0; c < d; c++) updated[labels[i]][c] += points[i][c];
				}
				for (int cluster = 0; cluster < k; cluster++) {
					if (counts[cluster] == 0) {
						int far = farthest(points, centers, labels);
						updated[cluster] = points[far].clone();
						labels[far] = cluster;
					} else {
						for (int c = 0; c < d; c++) updated[cluster][c] /= counts[cluster];
					}
				}
				double shift = 0;
				for (int cluster = 0; cluster < k; cluster++)
					shift += squaredDistance(centers[cluster], updated[cluster]);
				centers = updated;
				if (shift <= tolerance) {
					inertia = assign(points, centers, labels);
					break;
				}
			}
			if (best == null || inertia < best.inertia) {
				best = new KMeansResult();
				best.labels = labels;
				best.centers = centers;
				best.inertia = inertia;
			}
		}
		return renumber(best, k);
	}

	private static KMeansResult renumber(KMeansResult result, int k) {
		Integer[] order = new Integer[k];
		for (int c = 0; c < k; c++) order[c] = c;
		double[][] centers = result.centers;
		Arrays.sort(order, (a, b) -> {
			for (int c = 0; c < centers[a].length; c++) {
				int compare = Double.compare(centers[a][c], centers[b][c]);
				if (compare != 0) return compare;
			}
			return Integer.compare(a, b);
		});
		int[] newNumber = new int[k];
		double[][] newCenters = new double[k][];
		for (int c = 0; c < k; c++) {
			newNumber[order[c]] = c;
			newCenters[c] = centers[order[c]];
		}
		for (int i = 0; i < result.labels.length; i++)
			result.labels[i] = newNumber[result.labels[i]];
		result.centers = newCenters;
		return result;
	}

	private static double assign(double[][] points, double[][] centers, int[] labels) {
		double inertia = 0;
		for (int i = 0; i < points.length; i++) {
			int nearest = 0;
			double min = Double.POSITIVE_INFINITY;
			for (int c = 0; c < centers.length; c++) {
				double distance = squaredDistance(points[i], centers[c]);
				if (distance < min) { min = distance; nearest = c; }
			}
			labels[i] = nearest;
			inertia += min;
		}
		return inertia;
	}

	private static int farthest(double[][] points, double[][] centers, int[] labels) {
		int far = 0;
		double max = -1;
		for (int i = 0; i < points.length; i++) {
			double distance = squaredDistance(points[i], centers[labels[i]]);
			if (distance > max) { max = distance; far = i; }
		}
		return far;
	}

	/** k-means++: each new center is chosen with probability proportional to its squared distance */
	private static double[][] kmeansPlusPlus(double[][] points, int k, Random random) {
		int n = points.length;
		double[][] centers = new double[k][];
		centers[0] = points[random.nextInt(n)].clone();
		double[] distance = new double[n];
		for (int i = 0; i < n; i++) distance[i] = squaredDistance(points[i], centers[0]);
		for (int c = 1; c < k; c++) {
			double total = 0;
			for (double value: distance) total += value;
			int chosen;
			if (total <= 0) {
				chosen = random.nextInt(n);
			} else {
				double target = random.nextDouble()*total;
				chosen = n - 1;
				for (int i = 0; i < n; i++) {
					target -= distance[i];
					if (target < 0) { chosen = i; break; }
				}
			}
			centers[c] = points[chosen].clone();
			for (int i = 0; i < n; i++)
				distance[i] = Math.min(distance[i], squaredDistance(points[i], centers[c]));
		}
		return centers;
	}

	private static double squaredDistance(double[] a, double[] b) {
		double sum = 0;
		for (int i = 0; i < a.length; i++) {
			double d = a[i] - b[i];
			sum += d*d;
		}
		return sum;
	}

	private Integer[] makeResults() {
		int nRows = matrix.nRows(), nCols = matrix.nColumns();
		List<List<Integer>> rowGroups = new ArrayList<>();
		List<List<Integer>> colGroups = new ArrayList<>();
		for (int r = 0; r < nRowClusters; r++) rowGroups.add(new ArrayList<>());
		for (int c = 0; c < nColClusters; c++) colGroups.add(new ArrayList<>());
		for (int i = 0; i < nRows; i++) rowGroups.get(rowLabels[i]).add(i);
		for (int j = 0; j < nCols; j++) colGroups.get(colLabels[j]).add(j);

		// Each pair of a row cluster and a column cluster is a bicluster, numbered from 1
		clusterRows = new HashMap<>();
		clusterCols = new HashMap<>();
		clusterNodes = new HashMap<>();
		clusterAttrs = new HashMap<>();
		for (int r = 0; r < nRowClusters; r++) {
			for (int c = 0; c < nColClusters; c++) {
				List<Integer> rows = rowGroups.get(r), cols = colGroups.get(c);
				if (rows.isEmpty() || cols.isEmpty()) continue;
				int number = r*nColClusters + c + 1;
				clusterRows.put(number, rows);
				clusterCols.put(number, cols);
				List<Long> nodes = new ArrayList<>();
				for (int row: rows) nodes.add(matrix.getRowNode(row).getSUID());
				clusterNodes.put(number, nodes);
				List<String> attrs = new ArrayList<>();
				for (int col: cols) attrs.add(matrix.getColumnLabel(col));
				clusterAttrs.put(number, attrs);
			}
		}

		rowClusters = new int[nRows];
		colClusters = new int[nCols];
		biclusterMatrix = BiclusterUtils.checkerboardMatrix(network, matrix, rowGroups, colGroups,
		                                                    rowClusters, colClusters);
		Integer[] rowOrder = new Integer[nRows];
		for (int row = 0; row < nRows; row++) rowOrder[row] = row;
		return rowOrder;
	}
}
