package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BicFinder;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.work.TaskMonitor;

import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BiclusterUtils;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;

/**
 * BicFinder: each row's values are turned into a pattern of rises and falls between neighboring
 * columns.  Starting from each row, later rows are added in order of how many steps of the
 * pattern they share with it, as long as the bicluster stays consistent (ACSI, its average
 * consistency index, is at least alpha) and still has columns in common.  A bicluster is kept
 * if its rows are correlated (ASR, twice their average Spearman correlation, is at least delta)
 * and it isn't part of one already kept.
 *
 * The patterns are kept as bit sets, so comparing two or three rows takes a few operations.
 */
public class RunBicFinder {
	protected CyNetwork network;
	protected String[] weightAttributes;
	protected CyMatrix matrix;
	protected CyMatrix biclusterMatrix;
	protected int[] clusters;
	protected int[] colClusters;
	protected TaskMonitor monitor;
	protected boolean ignoreMissing = true;
	protected boolean selectedOnly = false;
	BicFinderContext context;
	double alpha;
	double delta;
	int nelements;
	int nattrs;
	private volatile boolean cancelled = false;

	protected Map<Integer,List<Integer>> clusterRows;
	protected Map<Integer,List<Integer>> clusterCols;
	protected Map<Integer,List<Long>> clusterNodes;
	protected Map<Integer,List<String>> clusterAttrs;

	public CyMatrix getMatrix() { return matrix; }
	public CyMatrix getBiclusterMatrix() { return biclusterMatrix; }
	public int[] getClustersArray() {return clusters;}
	/** The bicluster of each column of the bicluster matrix, or null if it has all of the columns */
	public int[] getColClustersArray() {return colClusters;}
	public void cancel() { cancelled = true; }

	public RunBicFinder(CyNetwork network, String weightAttributes[],
	                    TaskMonitor monitor, BicFinderContext context) {
		this.network = network;
		this.weightAttributes = weightAttributes;
		this.monitor = monitor;
		this.context = context;
		this.alpha = context.alpha.getValue();
		this.delta = context.delta.getValue();
		this.selectedOnly = context.selectedOnly;
	}

	public Integer[] cluster(boolean transpose) {
		// Create the matrix
		matrix = CyMatrixFactory.makeSmallMatrix(network, weightAttributes, selectedOnly, ignoreMissing, transpose, false);
		monitor.showMessage(TaskMonitor.Level.INFO,"cluster matrix has "+matrix.nRows()+" rows");
		monitor.setStatusMessage("Clustering...");

		nelements = matrix.nRows();
		nattrs = matrix.nColumns();
		double[][] data = BiclusterUtils.getData(matrix);
		Patterns patterns = new Patterns(data, nattrs);

		// Grow a bicluster from each row.  These don't depend on each other.
		List<Integer>[] rowGenes = new List[nelements];
		int[][] rowConditions = new int[nelements][];
		IntStream.range(0, nelements).parallel().forEach(i -> {
			if (!cancelled)
				grow(i, patterns, rowGenes, rowConditions);
		});
		if (cancelled) return null;

		// How correlated each one is (in parallel: this is the slowest part)
		double[] asr = new double[nelements];
		IntStream.range(0, nelements).parallel().forEach(i -> {
			if (!cancelled && rowGenes[i].size() >= 2)
				asr[i] = BiclusterUtils.asr(data, rowGenes[i], rowConditions[i]);
		});
		if (cancelled) return null;

		// Keep the ones that are correlated enough, in row order, leaving out any that are part
		// of one already kept
		clusterRows = new HashMap<Integer,List<Integer>>();
		clusterCols = new HashMap<Integer,List<Integer>>();
		BiclusterUtils.Kept kept = new BiclusterUtils.Kept(nelements);
		for (int i = 0; i < nelements; i++) {
			if (cancelled) return null;
			List<Integer> genes = rowGenes[i];
			if (genes.size() < 2) continue;
			int[] geneArray = BiclusterUtils.toArray(genes);
			if (kept.containsSuperset(geneArray, rowConditions[i])) continue;
			if (asr[i] >= delta) {
				int number = clusterRows.size()+1;
				clusterRows.put(number, genes);
				List<Integer> conditions = new ArrayList<>();
				for (int c: rowConditions[i]) conditions.add(c);
				clusterCols.put(number, conditions);
				kept.add(geneArray, rowConditions[i]);
			}
		}
		monitor.showMessage(TaskMonitor.Level.INFO, "Found "+clusterRows.size()+" biclusters");

		return makeResults();
	}

	/**
	 * The rise/fall pattern of every row, as bit sets: bit j is the step from column j to
	 * column j+1.  A missing value counts as 0.
	 */
	static class Patterns {
		final int words;
		final int steps;
		final long[][] up, down, flat;

		Patterns(double[][] data, int nattrs) {
			steps = Math.max(nattrs-1, 0);
			words = (nattrs+63) >>> 6;
			up = new long[data.length][words];
			down = new long[data.length][words];
			flat = new long[data.length][words];
			for (int i = 0; i < data.length; i++) {
				for (int j = 0; j < steps; j++) {
					double current = Double.isNaN(data[i][j]) ? 0.0 : data[i][j];
					double next = Double.isNaN(data[i][j+1]) ? 0.0 : data[i][j+1];
					long bit = 1L << (j & 63);
					if (current > next) down[i][j >>> 6] |= bit;
					else if (current < next) up[i][j >>> 6] |= bit;
					else flat[i][j >>> 6] |= bit;
				}
			}
		}

		/** The steps where rows i and j rise or fall together */
		long[] same(int i, int j) {
			long[] same = new long[words];
			for (int w = 0; w < words; w++)
				same[w] = (up[i][w] & up[j][w]) | (down[i][w] & down[j][w]) | (flat[i][w] & flat[j][w]);
			return same;
		}

		static int count(long[] bits) {
			int count = 0;
			for (long w: bits) count += Long.bitCount(w);
			return count;
		}

		static int countBoth(long[] a, long[] b) {
			int count = 0;
			for (int w = 0; w < a.length; w++) count += Long.bitCount(a[w] & b[w]);
			return count;
		}

		/** The columns at either end of the given steps: bits j and j+1 for each step j */
		static long[] columns(long[] steps) {
			long[] columns = new long[steps.length];
			long carry = 0;
			for (int w = 0; w < steps.length; w++) {
				columns[w] = steps[w] | (steps[w] << 1) | carry;
				carry = steps[w] >>> 63;
			}
			return columns;
		}

		/** True if any of the columns at either end of the steps is in the set of columns */
		static boolean anyColumn(long[] steps, long[] columns) {
			long carry = 0;
			for (int w = 0; w < steps.length; w++) {
				if (((steps[w] | (steps[w] << 1) | carry) & columns[w]) != 0) return true;
				carry = steps[w] >>> 63;
			}
			return false;
		}
	}

	/**
	 * Grow the bicluster for row i.  Only rows after i are added, in order of the number of
	 * steps they share with it (most first; rows with the same number in row order).
	 */
	private void grow(int i, Patterns patterns, List<Integer>[] rowGenes, int[][] rowConditions) {
		int n = nelements - i - 1;
		long[][] same = new long[n][];
		int[] counts = new int[n];
		int maxCSL = -1;
		for (int k = 0; k < n; k++) {
			same[k] = patterns.same(i, i+1+k);
			counts[k] = Patterns.count(same[k]);
			maxCSL = Math.max(maxCSL, counts[k]);
		}

		// Counting sort by count, most first
		int[] order = new int[n];
		int[] start = new int[patterns.steps+2];
		for (int k = 0; k < n; k++) start[patterns.steps - counts[k] + 1]++;
		for (int c = 1; c < start.length; c++) start[c] += start[c-1];
		for (int k = 0; k < n; k++) order[start[patterns.steps - counts[k]]++] = k;

		List<Integer> genes = new ArrayList<>();
		long[] conditions = new long[patterns.words];
		for (int j = 0; j < nattrs; j++) conditions[j >>> 6] |= 1L << (j & 63);
		List<long[]> added = new ArrayList<>(); // The steps i shares with each row added
		long pairCount = 0; // The steps i shares with both rows of each pair of rows added
		for (int o = 0; o < n; o++) {
			int k = order[o];
			if (!Patterns.anyColumn(same[k], conditions)) continue;

			int size = genes.isEmpty() ? 2 : genes.size()+1;
			long newPairCount = pairCount;
			double acsi = 1.0;
			if (size > 2) {
				for (long[] a: added)
					newPairCount += Patterns.countBoth(a, same[k]);
				acsi = acsi(newPairCount, maxCSL, size);
			}
			if (acsi >= alpha) {
				if (genes.isEmpty()) genes.add(i);
				genes.add(i+1+k);
				long[] columns = Patterns.columns(same[k]);
				for (int w = 0; w < conditions.length; w++) conditions[w] &= columns[w];
				added.add(same[k]);
				pairCount = newPairCount;
			}
		}
		genes.sort(null);
		rowGenes[i] = genes;
		int[] conditionList = new int[nattrs];
		int nConditions = 0;
		for (int j = 0; j < nattrs; j++)
			if ((conditions[j >>> 6] & (1L << (j & 63))) != 0) conditionList[nConditions++] = j;
		rowConditions[i] = java.util.Arrays.copyOf(conditionList, nConditions);
	}

	/**
	 * The average consistency index of a bicluster of the given size (at least 3), from the
	 * total number of steps that its first row shares with both rows of each pair of the others.
	 */
	static double acsi(long pairCount, int maxCSL, int size) {
		double acsi = (double)pairCount / maxCSL;
		acsi *= 2;
		acsi /= ((double)(size-1)*(size-2));
		return acsi;
	}

	private Integer[] makeResults() {
		List<Integer> numbers = new ArrayList<>(clusterRows.keySet());
		numbers.sort(null);
		List<List<Integer>> rows = new ArrayList<>();
		List<List<Integer>> cols = new ArrayList<>();
		int totalRows = 0;
		int totalCols = 0;
		clusterNodes = new HashMap<Integer,List<Long>>();
		clusterAttrs = new HashMap<Integer,List<String>>();
		for (Integer number: numbers) {
			List<Integer> genes = clusterRows.get(number);
			List<Integer> conditions = clusterCols.get(number);
			rows.add(genes);
			cols.add(conditions);
			totalRows += genes.size();
			totalCols += conditions.size();
			List<Long> nodes = new ArrayList<Long>();
			for (Integer node: genes)
				nodes.add(matrix.getRowNode(node).getSUID());
			clusterNodes.put(number, nodes);
			List<String> attrs = new ArrayList<String>();
			for (Integer cond: conditions)
				attrs.add(matrix.getColumnLabel(cond));
			clusterAttrs.put(number, attrs);
		}
		clusters = new int[totalRows];
		if (BiclusterUtils.fitsBlockLayout(totalRows, totalCols)) {
			colClusters = new int[totalCols];
			biclusterMatrix = BiclusterUtils.blockMatrix(network, matrix, numbers, rows, cols, clusters, colClusters);
		} else {
			// Too many biclusters to show each against its own columns
			colClusters = null;
			biclusterMatrix = BiclusterUtils.fullMatrix(network, matrix, numbers, rows, clusters);
		}
		// The rows are already grouped by bicluster, in the order the heat map lists them
		Integer[] rowOrder = new Integer[clusters.length];
		for (int row = 0; row < rowOrder.length; row++) rowOrder[row] = row;
		return rowOrder;
	}

	public Map<Integer, List<Long>> getClusterNodes(){
		return clusterNodes;
	}

	public Map<Integer, List<String>> getClusterAttrs(){
		return clusterAttrs;
	}
}
