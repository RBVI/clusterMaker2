package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.ChengChurch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.work.TaskMonitor;

import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BiclusterUtils;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;

/**
 * Cheng and Church's biclustering algorithm (Cheng Y, Church GM. Biclustering of expression
 * data. ISMB 2000).  Each bicluster is found by deleting rows and columns from the whole matrix
 * until its mean squared residue (MSR) is at most delta, then adding back rows and columns that
 * don't increase it.  The bicluster's values are then replaced by random ones, so that the next
 * bicluster is a different one.
 *
 * As in the paper, rows (or columns) are deleted several at a time while there are more than
 * 100 of them: all those whose residue is more than alpha times the MSR.  The random values come
 * from a fixed seed, so the same data and settings give the same biclusters.
 */
public class RunChengChurch {
	/** Delete several rows or columns at a time while there are more than this many */
	static final int MULTIPLE_DELETION = 100;
	static final long SEED = 1L;

	protected CyNetwork network;
	protected String[] weightAttributes;
	protected CyMatrix matrix;
	protected CyMatrix biclusterMatrix;
	protected double arr[][];
	protected int[] rowClusters;
	protected int[] colClusters;
	protected TaskMonitor monitor;
	protected boolean ignoreMissing = true;
	protected boolean selectedOnly = false;
	ChengChurchContext context;
	protected int nClusters;
	double delta;
	double alpha;
	double matrixMax;
	double matrixMin;
	private volatile boolean cancelled = false;

	protected Map<Integer,List<Integer>> clusterRows;
	protected Map<Integer,List<Integer>> clusterCols;
	protected Map<Integer,List<Long>> clusterNodes;
	protected Map<Integer,List<String>> clusterAttrs;

	public RunChengChurch(CyNetwork network, String weightAttributes[],
	                      TaskMonitor monitor, ChengChurchContext context) {
		this.network = network;
		this.weightAttributes = weightAttributes;
		this.monitor = monitor;
		this.context = context;
		this.nClusters = context.nClusters;
		this.delta = context.delta;
		this.alpha = context.alpha.getValue();
		this.selectedOnly = context.selectedOnly;
	}

	public CyMatrix getMatrix() { return matrix; }
	public CyMatrix getBiclusterMatrix() { return biclusterMatrix; }
	public int getNClusters() {return nClusters;}
	public int[] getRowClustersArray() {return rowClusters;}
	public int[] getColClustersArray() {return colClusters;}
	public void cancel() { cancelled = true; }

	public Integer[] cluster(boolean transpose) {
		// Create the matrix
		matrix = CyMatrixFactory.makeSmallMatrix(network, weightAttributes, selectedOnly, ignoreMissing, transpose, false);
		monitor.showMessage(TaskMonitor.Level.INFO,"cluster matrix has "+matrix.nRows()+" rows");

		if (context.normalize)
			matrix.ops().normalize();

		monitor.setStatusMessage("Clustering...");

		int nelements = matrix.nRows();
		int nattrs = matrix.nColumns();
		arr = BiclusterUtils.getData(matrix);
		Random random = new Random(SEED);

		// Missing values are replaced by random ones from the range of the data
		setMatrixMinMax();
		for (int i = 0; i < nelements; i++)
			for (int j = 0; j < nattrs; j++)
				if (Double.isNaN(arr[i][j]))
					arr[i][j] = randomValue(random);

		clusterRows = new HashMap<Integer,List<Integer>>();
		clusterCols = new HashMap<Integer,List<Integer>>();
		clusterNodes = new HashMap<Integer,List<Long>>();
		clusterAttrs = new HashMap<Integer,List<String>>();
		List<Integer> numbers = new ArrayList<>();
		List<List<Integer>> rowLists = new ArrayList<>();
		List<List<Integer>> colLists = new ArrayList<>();
		int totalRows = 0;
		int totalCols = 0;

		for (int iter = 0; iter < nClusters; iter++) {
			if (cancelled) return null;
			monitor.setStatusMessage("Finding bicluster "+(iter+1)+" of "+nClusters);
			monitor.setProgress((double)iter/nClusters);
			int[] rows = range(nelements);
			int[] cols = range(nattrs);
			int[][] found = findBicluster(rows, cols);
			rows = found[0];
			cols = found[1];

			List<Integer> rowList = new ArrayList<>();
			List<Long> nodes = new ArrayList<Long>();
			for (int row: rows) {
				rowList.add(row);
				nodes.add(matrix.getRowNode(row).getSUID());
			}
			List<Integer> colList = new ArrayList<>();
			List<String> attrs = new ArrayList<String>();
			for (int col: cols) {
				colList.add(col);
				attrs.add(matrix.getColumnLabel(col));
			}
			clusterRows.put(iter, rowList);
			clusterCols.put(iter, colList);
			clusterNodes.put(iter, nodes);
			clusterAttrs.put(iter, attrs);
			numbers.add(iter);
			rowLists.add(rowList);
			colLists.add(colList);
			totalRows += rows.length;
			totalCols += cols.length;

			// Mask the bicluster with random values, so the next one is different
			for (int row: rows)
				for (int col: cols)
					arr[row][col] = randomValue(random);
		}

		rowClusters = new int[totalRows];
		colClusters = new int[totalCols];
		biclusterMatrix = BiclusterUtils.blockMatrix(network, matrix, numbers, rowLists, colLists,
		                                             rowClusters, colClusters);
		Integer[] rowOrder = new Integer[totalRows];
		for (int row = 0; row < totalRows; row++) rowOrder[row] = row;
		return rowOrder;
	}

	private double randomValue(Random random) {
		return random.nextDouble()*(matrixMax - matrixMin) + matrixMin;
	}

	/** The range of the values that aren't missing */
	public void setMatrixMinMax() {
		matrixMax = Double.NEGATIVE_INFINITY;
		matrixMin = Double.POSITIVE_INFINITY;
		for (double[] row: arr) {
			for (double value: row) {
				if (Double.isNaN(value)) continue;
				if (value > matrixMax) matrixMax = value;
				if (value < matrixMin) matrixMin = value;
			}
		}
		if (matrixMax < matrixMin) { matrixMax = 0.0; matrixMin = 0.0; }
	}

	private static int[] range(int n) {
		int[] range = new int[n];
		for (int i = 0; i < n; i++) range[i] = i;
		return range;
	}

	/** The mean squared residue of a submatrix, and the mean squared residue of each row and column */
	static class Residues {
		double msr;
		double[] rowMSR;
		double[] colMSR;
		double[] rowMeans;
		double[] colMeans;
		double mean;
	}

	Residues residues(int[] rows, int[] cols) {
		Residues r = means(rows, cols);
		int nr = rows.length, nc = cols.length;
		r.rowMSR = new double[nr];
		r.colMSR = new double[nc];
		double total = 0.0;
		for (int i = 0; i < nr; i++) {
			double[] values = arr[rows[i]];
			double rowMean = r.rowMeans[i];
			double rowSum = 0.0;
			for (int j = 0; j < nc; j++) {
				double residue = values[cols[j]] - rowMean - r.colMeans[j] + r.mean;
				double squared = residue*residue;
				rowSum += squared;
				r.colMSR[j] += squared;
			}
			r.rowMSR[i] = rowSum/nc;
			total += rowSum;
		}
		for (int j = 0; j < nc; j++) r.colMSR[j] /= nr;
		r.msr = total/((double)nr*nc);
		return r;
	}

	/** Row means, column means and the overall mean of a submatrix */
	Residues means(int[] rows, int[] cols) {
		Residues r = new Residues();
		int nr = rows.length, nc = cols.length;
		r.rowMeans = new double[nr];
		r.colMeans = new double[nc];
		double total = 0.0;
		for (int i = 0; i < nr; i++) {
			double[] values = arr[rows[i]];
			double sum = 0.0;
			for (int j = 0; j < nc; j++) {
				double v = values[cols[j]];
				sum += v;
				r.colMeans[j] += v;
			}
			r.rowMeans[i] = sum/nc;
			total += sum;
		}
		for (int j = 0; j < nc; j++) r.colMeans[j] /= nr;
		r.mean = total/((double)nr*nc);
		return r;
	}

	/** Find a bicluster, starting from the given rows and columns.  Returns its rows and columns. */
	int[][] findBicluster(int[] rows, int[] cols) {
		Residues r = residues(rows, cols);

		// Multiple node deletion
		while (r.msr > delta && (rows.length > MULTIPLE_DELETION || cols.length > MULTIPLE_DELETION)) {
			if (cancelled) break;
			boolean changed = false;
			if (rows.length > MULTIPLE_DELETION) {
				int[] kept = keep(rows, r.rowMSR, alpha*r.msr);
				if (kept.length < rows.length && kept.length > 0) {
					rows = kept;
					changed = true;
					r = residues(rows, cols);
				}
			}
			if (cols.length > MULTIPLE_DELETION) {
				int[] kept = keep(cols, r.colMSR, alpha*r.msr);
				if (kept.length < cols.length && kept.length > 0) {
					cols = kept;
					changed = true;
					r = residues(rows, cols);
				}
			}
			if (!changed) break;
		}

		// Single node deletion: delete the row or column with the largest residue
		while (r.msr > delta && rows.length > 1 && cols.length > 1) {
			if (cancelled) break;
			int maxRow = maxIndex(r.rowMSR);
			int maxCol = maxIndex(r.colMSR);
			if (r.rowMSR[maxRow] > r.colMSR[maxCol])
				rows = remove(rows, maxRow);
			else
				cols = remove(cols, maxCol);
			r = residues(rows, cols);
		}

		// Node addition: add columns, then rows (or rows that are the inverse of the pattern),
		// whose residue is no more than the bicluster's
		int nelements = arr.length;
		int nattrs = nelements == 0 ? 0 : arr[0].length;
		while (!cancelled) {
			int nRows = rows.length;
			int nCols = cols.length;

			r = residues(rows, cols);
			int[] otherCols = complement(cols, nattrs);
			List<Integer> addCols = new ArrayList<>();
			for (int col: otherCols) {
				double colMean = 0.0;
				for (int row: rows) colMean += arr[row][col];
				colMean /= rows.length;
				double sum = 0.0;
				for (int i = 0; i < rows.length; i++) {
					double residue = arr[rows[i]][col] - r.rowMeans[i] - colMean + r.mean;
					sum += residue*residue;
				}
				if (sum/rows.length <= r.msr) addCols.add(col);
			}
			cols = merge(cols, addCols);

			r = residues(rows, cols);
			int[] otherRows = complement(rows, nelements);
			List<Integer> addRows = new ArrayList<>();
			for (int row: otherRows) {
				double[] values = arr[row];
				double rowMean = 0.0;
				for (int col: cols) rowMean += values[col];
				rowMean /= cols.length;
				double sum = 0.0;
				double sumInverted = 0.0;
				for (int j = 0; j < cols.length; j++) {
					double residue = values[cols[j]] - rowMean - r.colMeans[j] + r.mean;
					double inverted = -values[cols[j]] + rowMean - r.colMeans[j] + r.mean;
					sum += residue*residue;
					sumInverted += inverted*inverted;
				}
				if (sum/cols.length <= r.msr || sumInverted/cols.length <= r.msr) addRows.add(row);
			}
			rows = merge(rows, addRows);

			if (rows.length == nRows && cols.length == nCols) break;
		}
		return new int[][] {rows, cols};
	}

	/** The members whose residue is no more than the cutoff */
	private static int[] keep(int[] members, double[] residues, double cutoff) {
		int[] kept = new int[members.length];
		int n = 0;
		for (int i = 0; i < members.length; i++)
			if (residues[i] <= cutoff) kept[n++] = members[i];
		return Arrays.copyOf(kept, n);
	}

	/** The first index of the largest value */
	private static int maxIndex(double[] values) {
		int max = 0;
		for (int i = 1; i < values.length; i++)
			if (values[i] > values[max]) max = i;
		return max;
	}

	private static int[] remove(int[] members, int index) {
		int[] result = new int[members.length-1];
		System.arraycopy(members, 0, result, 0, index);
		System.arraycopy(members, index+1, result, index, members.length-index-1);
		return result;
	}

	/** The numbers from 0 to n-1 that aren't in the sorted array */
	private static int[] complement(int[] members, int n) {
		int[] result = new int[n-members.length];
		int k = 0, m = 0;
		for (int i = 0; i < n; i++) {
			if (m < members.length && members[m] == i) m++;
			else result[k++] = i;
		}
		return result;
	}

	/** Merge a sorted list into a sorted array */
	private static int[] merge(int[] members, List<Integer> added) {
		if (added.isEmpty()) return members;
		int[] result = new int[members.length+added.size()];
		int i = 0, j = 0, n = 0;
		while (i < members.length || j < added.size()) {
			if (j >= added.size() || (i < members.length && members[i] < added.get(j))) result[n++] = members[i++];
			else result[n++] = added.get(j++);
		}
		return result;
	}

	public Map<Integer, List<Integer>> getClusterRows(){
		return clusterRows;
	}

	public Map<Integer, List<Integer>> getClusterCols(){
		return clusterCols;
	}

	public Map<Integer, List<Long>> getClusterNodes(){
		return clusterNodes;
	}

	public Map<Integer, List<String>> getClusterAttrs(){
		return clusterAttrs;
	}
}
