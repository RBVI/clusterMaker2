package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers;

import java.util.Arrays;
import java.util.List;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;

/**
 * Helpers shared by the bicluster algorithms (BiMine, BicFinder and Cheng & Church).
 */
public class BiclusterUtils {

	/**
	 * Copy the values of a matrix into an array, with NaN for missing values.
	 */
	public static double[][] getData(CyMatrix matrix) {
		double[][] data = new double[matrix.nRows()][matrix.nColumns()];
		for (int row = 0; row < data.length; row++)
			for (int col = 0; col < data[row].length; col++)
				data[row][col] = matrix.doubleValue(row, col);
		return data;
	}

	/**
	 * Spearman's rank correlation of two rows over the given columns, using only the columns
	 * where both rows have a value.  Ties get the average of their ranks.  With fewer than two
	 * such columns there is nothing to correlate, and the result is 0.
	 */
	public static double spearman(double[] a, double[] b, int[] columns) {
		double[] x = new double[columns.length];
		double[] y = new double[columns.length];
		int n = 0;
		for (int col: columns) {
			if (Double.isNaN(a[col]) || Double.isNaN(b[col])) continue;
			x[n] = a[col];
			y[n++] = b[col];
		}
		if (n < 2) return 0.0;
		return spearman(ranks(x, n), ranks(y, n));
	}

	/**
	 * Spearman's rank correlation from two arrays of ranks of the same length (at least 2).
	 */
	public static double spearman(double[] rank1, double[] rank2) {
		int n = rank1.length;
		double sumD2 = 0.0;
		for (int k = 0; k < n; k++) {
			double d = rank1[k] - rank2[k];
			sumD2 += d*d;
		}
		return 1.0 - (6.0*sumD2/((double)n*((double)n*n-1.0)));
	}

	/**
	 * The ranks (from 0) of the first n values; equal values get the average of their ranks.
	 */
	public static double[] ranks(double[] values, int n) {
		Integer[] order = new Integer[n];
		for (int i = 0; i < n; i++) order[i] = i;
		Arrays.sort(order, (i, j) -> Double.compare(values[i], values[j]));
		double[] rank = new double[n];
		int i = 0;
		while (i < n) {
			int j = i+1;
			while (j < n && values[order[j]] == values[order[i]]) j++;
			double r = i + (j-i-1)/2.0;
			for (int k = i; k < j; k++) rank[order[k]] = r;
			i = j;
		}
		return rank;
	}

	/**
	 * Average Spearman correlation between the rows of a bicluster, over its columns, times two:
	 * the "ASR" (average Spearman's rho) of BiMine and BicFinder.
	 */
	public static double asr(double[][] data, List<Integer> rows, int[] columns) {
		int g = rows.size();
		// Rows with a value in every column are ranked once
		double[][] fullRanks = new double[g][];
		for (int i = 0; i < g; i++) {
			double[] row = data[rows.get(i)];
			double[] v = new double[columns.length];
			boolean complete = true;
			for (int c = 0; c < columns.length && complete; c++) {
				v[c] = row[columns[c]];
				if (Double.isNaN(v[c])) complete = false;
			}
			if (complete && columns.length >= 2)
				fullRanks[i] = ranks(v, columns.length);
		}

		double sum = 0.0;
		for (int i = 0; i < g; i++) {
			for (int j = i+1; j < g; j++) {
				if (fullRanks[i] != null && fullRanks[j] != null)
					sum += spearman(fullRanks[i], fullRanks[j]);
				else
					sum += spearman(data[rows.get(i)], data[rows.get(j)], columns);
			}
		}
		sum /= (double)g*(g-1);
		return 2*sum;
	}

	/**
	 * The "label\tbicluster" list that the heat map uses to find the bicluster of each row or
	 * column of the bicluster matrix.
	 */
	public static List<String> clusterHeaders(int[] clusters, String[] labels) {
		List<String> headers = new java.util.ArrayList<>();
		for (int i = 0; i < clusters.length; i++)
			headers.add(labels[i]+"\t"+clusters[i]);
		return headers;
	}

	/**
	 * Biclusters kept so far, indexed by row, to check quickly whether a new one is part of one
	 * of them.
	 */
	public static class Kept {
		private final List<java.util.BitSet> rows = new java.util.ArrayList<>();
		private final List<java.util.BitSet> columns = new java.util.ArrayList<>();
		private final List<Integer>[] byRow;

		public Kept(int nRows) {
			byRow = new List[nRows];
		}

		public void add(int[] rowArray, int[] columnArray) {
			int index = rows.size();
			rows.add(bits(rowArray));
			columns.add(bits(columnArray));
			for (int row: rowArray) {
				if (byRow[row] == null) byRow[row] = new java.util.ArrayList<>();
				byRow[row].add(index);
			}
		}

		/** True if a kept bicluster has all of these rows and columns */
		public boolean containsSuperset(int[] rowArray, int[] columnArray) {
			if (rowArray.length == 0) return !rows.isEmpty();
			List<Integer> candidates = byRow[rowArray[0]];
			if (candidates == null) return false;
			for (int index: candidates) {
				java.util.BitSet r = rows.get(index), c = columns.get(index);
				boolean all = true;
				for (int row: rowArray) if (!r.get(row)) { all = false; break; }
				if (!all) continue;
				for (int col: columnArray) if (!c.get(col)) { all = false; break; }
				if (all) return true;
			}
			return false;
		}

		private static java.util.BitSet bits(int[] values) {
			java.util.BitSet bits = new java.util.BitSet();
			for (int v: values) bits.set(v);
			return bits;
		}
	}

	/**
	 * The result of a bicluster command, as JSON or text: each bicluster's nodes and columns.
	 */
	@SuppressWarnings("unchecked")
	public static <R> R getResults(Class<? extends R> type, CyNetwork network,
	                               java.util.Map<Integer, List<Long>> nodes,
	                               java.util.Map<Integer, List<String>> columns) {
		List<Integer> numbers = new java.util.ArrayList<>();
		if (nodes != null) numbers.addAll(nodes.keySet());
		numbers.sort(null);
		if (type.equals(org.cytoscape.work.json.JSONResult.class)) {
			org.cytoscape.work.json.JSONResult json = () -> {
				StringBuilder s = new StringBuilder("{\"biclusters\":[");
				for (int b = 0; b < numbers.size(); b++) {
					Integer number = numbers.get(b);
					if (b > 0) s.append(",");
					s.append("{\"number\":").append(number).append(",\"nodes\":[");
					List<Long> suids = nodes.get(number);
					for (int i = 0; i < suids.size(); i++) {
						if (i > 0) s.append(",");
						s.append("{\"suid\":").append(suids.get(i)).append(",\"name\":")
						 .append(quote(name(network, suids.get(i)))).append("}");
					}
					s.append("],\"columns\":[");
					List<String> cols = columns.get(number);
					for (int c = 0; c < cols.size(); c++) {
						if (c > 0) s.append(",");
						s.append(quote(cols.get(c)));
					}
					s.append("]}");
				}
				return s.append("]}").toString();
			};
			return (R)json;
		}
		StringBuilder s = new StringBuilder();
		s.append(numbers.size()).append(" biclusters\n");
		for (Integer number: numbers) {
			s.append("Bicluster ").append(number).append(": ").append(nodes.get(number).size())
			 .append(" nodes, ").append(columns.get(number).size()).append(" columns ")
			 .append(columns.get(number)).append("\n");
		}
		return (R)s.toString();
	}

	private static String name(CyNetwork network, Long suid) {
		org.cytoscape.model.CyNode node = network.getNode(suid);
		return node == null ? null : network.getRow(node).get(CyNetwork.NAME, String.class);
	}

	static String quote(String s) {
		if (s == null) return "null";
		StringBuilder q = new StringBuilder("\"");
		for (char c: s.toCharArray()) {
			if (c == '"' || c == '\\') q.append('\\').append(c);
			else if (c < 0x20) q.append(String.format("\\u%04x", (int)c));
			else q.append(c);
		}
		return q.append('"').toString();
	}

	public static int[] toArray(List<Integer> list) {
		int[] array = new int[list.size()];
		for (int i = 0; i < array.length; i++) array[i] = list.get(i);
		return array;
	}

	/** The largest block matrix (rows times columns) to build; past this, use {@link #fullMatrix} */
	public static final long MAX_BLOCK_CELLS = 5000000L;

	public static boolean fitsBlockLayout(int totalRows, int totalCols) {
		return (long)totalRows*totalCols <= MAX_BLOCK_CELLS;
	}

	/**
	 * Build the matrix shown in the heat map when there are too many biclusters for
	 * {@link #blockMatrix}: the rows of each bicluster in turn, with all of the columns.
	 *
	 * @param rowClusters filled with the bicluster number of each row of the result
	 */
	public static CyMatrix fullMatrix(CyNetwork network, CyMatrix matrix, List<Integer> numbers,
	                                  List<List<Integer>> rows, int[] rowClusters) {
		int nattrs = matrix.nColumns();
		CyMatrix result = CyMatrixFactory.makeSmallMatrix(network, rowClusters.length, nattrs);
		CyNode[] rowNodes = new CyNode[rowClusters.length];
		for (int c = 0; c < nattrs; c++)
			result.setColumnLabel(c, matrix.getColumnLabel(c));
		int row = 0;
		for (int b = 0; b < rows.size(); b++) {
			for (int node: rows.get(b)) {
				result.setRowLabel(row, matrix.getRowLabel(node));
				rowNodes[row] = matrix.getRowNode(node);
				for (int c = 0; c < nattrs; c++)
					result.setValue(row, c, matrix.getValue(node, c));
				rowClusters[row] = numbers.get(b);
				row++;
			}
		}
		result.setRowNodes(rowNodes);
		return result;
	}

	/**
	 * Build the matrix shown in the heat map: the rows of each bicluster in turn, and the columns
	 * of each bicluster in turn, with every value filled in, so that each bicluster shows as a
	 * block on the diagonal against the values around it (a checkerboard).  A row or column that
	 * is in several biclusters appears once for each.
	 *
	 * @param rowClusters filled with the bicluster number of each row of the result
	 * @param colClusters filled with the bicluster number of each column of the result
	 */
	public static CyMatrix blockMatrix(CyNetwork network, CyMatrix matrix, List<Integer> numbers,
	                                   List<List<Integer>> rows, List<List<Integer>> columns,
	                                   int[] rowClusters, int[] colClusters) {
		int totalRows = rowClusters.length;
		int totalCols = colClusters.length;
		CyMatrix result = CyMatrixFactory.makeSmallMatrix(network, totalRows, totalCols);
		CyNode[] rowNodes = new CyNode[totalRows];
		int[] columnOrder = new int[totalCols];
		int col = 0;
		for (int b = 0; b < columns.size(); b++) {
			for (int c: columns.get(b)) {
				result.setColumnLabel(col, matrix.getColumnLabel(c));
				colClusters[col] = numbers.get(b);
				columnOrder[col++] = c;
			}
		}
		int row = 0;
		for (int b = 0; b < rows.size(); b++) {
			for (int node: rows.get(b)) {
				result.setRowLabel(row, matrix.getRowLabel(node));
				rowNodes[row] = matrix.getRowNode(node);
				for (int c = 0; c < totalCols; c++)
					result.setValue(row, c, matrix.getValue(node, columnOrder[c]));
				rowClusters[row] = numbers.get(b);
				row++;
			}
		}
		result.setRowNodes(rowNodes);
		return result;
	}

	/**
	 * Build the matrix shown in the heat map for a checkerboard of biclusters, where every row is
	 * in one row cluster and every column in one column cluster: the rows grouped by row cluster
	 * and the columns by column cluster, each once, with every value.  Fills in the row cluster
	 * (from 1) of each row and the column cluster (from 1) of each column.
	 */
	public static CyMatrix checkerboardMatrix(CyNetwork network, CyMatrix matrix,
	                                          List<List<Integer>> rowGroups, List<List<Integer>> colGroups,
	                                          int[] rowClusters, int[] colClusters) {
		CyMatrix result = CyMatrixFactory.makeSmallMatrix(network, rowClusters.length, colClusters.length);
		int[] columnOrder = new int[colClusters.length];
		int col = 0;
		for (int g = 0; g < colGroups.size(); g++) {
			for (int c: colGroups.get(g)) {
				result.setColumnLabel(col, matrix.getColumnLabel(c));
				colClusters[col] = g + 1;
				columnOrder[col++] = c;
			}
		}
		CyNode[] rowNodes = new CyNode[rowClusters.length];
		int row = 0;
		for (int g = 0; g < rowGroups.size(); g++) {
			for (int node: rowGroups.get(g)) {
				result.setRowLabel(row, matrix.getRowLabel(node));
				rowNodes[row] = matrix.getRowNode(node);
				for (int c = 0; c < columnOrder.length; c++)
					result.setValue(row, c, matrix.getValue(node, columnOrder[c]));
				rowClusters[row] = g + 1;
				row++;
			}
		}
		result.setRowNodes(rowNodes);
		return result;
	}
}
