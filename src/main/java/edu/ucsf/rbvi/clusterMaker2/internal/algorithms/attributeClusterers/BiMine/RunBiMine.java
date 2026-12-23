package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BiMine;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.work.TaskMonitor;

import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BiclusterUtils;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;

/**
 * BiMine: each row keeps only the columns where its value differs from its average by more
 * than delta (relative to the average).  A bicluster enumeration tree (BET) is then built level
 * by level: each node is combined with each later node that has the same parent, joining their
 * rows and keeping the columns they share, and the combination becomes a child if its rows are
 * correlated over those columns (ASR, their average Spearman correlation, is at least alpha).
 * The leaves of the tree, other than single rows and those that are part of another leaf, are
 * the biclusters.
 *
 * The number of nodes can grow exponentially with the number of rows, so this is only practical
 * for small data sets or strict thresholds.
 */
public class RunBiMine {
	protected CyNetwork network;
	protected String[] weightAttributes;
	protected CyMatrix matrix;
	protected CyMatrix biclusterMatrix;
	protected int[] clusters;
	protected int[] colClusters;
	protected TaskMonitor monitor;
	protected boolean ignoreMissing = true;
	protected boolean selectedOnly = false;
	BiMineContext context;
	double delta;
	double alpha;
	int minColumns;
	private volatile boolean cancelled = false;

	/** Stop if a level of the tree has more nodes than this: the thresholds are too loose */
	public static long MAX_NODES = 2000000L;
	private final java.util.concurrent.atomic.AtomicLong levelNodes = new java.util.concurrent.atomic.AtomicLong();

	protected Map<Integer,List<Long>> clusterNodes;
	protected Map<Integer,List<String>> clusterAttrs;

	public CyMatrix getMatrix() { return matrix; }
	public CyMatrix getBiclusterMatrix() { return biclusterMatrix; }
	public int[] getClustersArray() {return clusters;}
	/** The bicluster of each column of the bicluster matrix, or null if it has all of the columns */
	public int[] getColClustersArray() {return colClusters;}
	public void cancel() { cancelled = true; }

	public RunBiMine(CyNetwork network, String weightAttributes[],
	                 TaskMonitor monitor, BiMineContext context) {
		this.network = network;
		this.weightAttributes = weightAttributes;
		this.monitor = monitor;
		this.context = context;
		this.delta = context.delta.getValue();
		this.alpha = context.alpha;
		this.minColumns = Math.max(1, context.minColumns);
		this.selectedOnly = context.selectedOnly;
	}

	/** A node of the bicluster enumeration tree */
	static class Node {
		final int[] genes;      // Sorted
		final int[] conditions; // Sorted
		List<Node> children = null;
		Node(int[] genes, int[] conditions) { this.genes = genes; this.conditions = conditions; }
	}

	public Integer[] cluster(boolean transpose) {
		matrix = CyMatrixFactory.makeSmallMatrix(network, weightAttributes, selectedOnly, ignoreMissing, transpose, false);
		monitor.showMessage(TaskMonitor.Level.INFO,"cluster matrix has "+matrix.nRows()+" rows");
		monitor.setStatusMessage("Clustering...");

		int nelements = matrix.nRows();
		double[][] data = BiclusterUtils.getData(matrix);

		// The first level: one node for each row, with its significant columns
		List<Node> level = new ArrayList<>();
		for (int i = 0; i < nelements; i++)
			level.add(new Node(new int[] {i}, significantColumns(data[i])));

		// Each level's children are found from nodes with the same parent, so the nodes are
		// kept in groups of siblings
		List<List<Node>> families = new ArrayList<>();
		families.add(level);
		List<Node> leaves = new ArrayList<>();
		int levelNumber = 1;
		while (!families.isEmpty()) {
			if (cancelled) return null;
			monitor.setStatusMessage("Level "+levelNumber+": "+
			                         families.stream().mapToInt(List::size).sum()+" nodes");
			// Each node's children only depend on its siblings
			List<Node> nodes = new ArrayList<>();
			List<List<Node>> siblings = new ArrayList<>();
			List<Integer> positions = new ArrayList<>();
			for (List<Node> family: families) {
				for (int p = 0; p < family.size(); p++) {
					nodes.add(family.get(p));
					siblings.add(family);
					positions.add(p);
				}
			}
			final double[][] values = data;
			levelNodes.set(0);
			java.util.stream.IntStream.range(0, nodes.size()).parallel().forEach(n -> {
				if (!cancelled && levelNodes.get() <= MAX_NODES)
					nodes.get(n).children = children(values, siblings.get(n), positions.get(n));
			});
			if (cancelled) return null;
			if (levelNodes.get() > MAX_NODES) {
				monitor.showMessage(TaskMonitor.Level.ERROR,
				                    "Stopped: more than "+MAX_NODES+" candidate biclusters with "+(levelNumber+1)+
				                    " rows.  Try a higher ASR threshold, preprocessing threshold or minimum number of columns.");
				return null;
			}

			List<List<Node>> nextFamilies = new ArrayList<>();
			for (Node node: nodes) {
				if (node.children.isEmpty())
					leaves.add(node);
				else
					nextFamilies.add(node.children);
			}
			families = nextFamilies;
			levelNumber++;
		}

		List<Node> biclusters = getBiclusters(leaves);
		monitor.showMessage(TaskMonitor.Level.INFO, "Found "+biclusters.size()+" biclusters");
		return makeResults(biclusters);
	}

	/**
	 * The columns where a row's value differs from the row's average by more than delta,
	 * relative to the average.
	 */
	private int[] significantColumns(double[] row) {
		double sum = 0.0;
		int count = 0;
		for (double v: row) {
			if (!Double.isNaN(v)) { sum += v; count++; }
		}
		double avg = count == 0 ? 0.0 : sum/count;
		List<Integer> columns = new ArrayList<>();
		if (avg != 0.0) {
			for (int j = 0; j < row.length; j++) {
				if (!Double.isNaN(row[j]) && Math.abs(row[j]-avg)/Math.abs(avg) > delta)
					columns.add(j);
			}
		}
		return BiclusterUtils.toArray(columns);
	}

	/** The children of the node at the given position among its siblings */
	private List<Node> children(double[][] data, List<Node> siblings, int position) {
		Node node = siblings.get(position);
		List<Node> children = new ArrayList<>();
		for (int s = position+1; s < siblings.size(); s++) {
			Node sibling = siblings.get(s);
			int[] conditions = intersection(node.conditions, sibling.conditions);
			if (conditions.length < minColumns) continue;
			int[] genes = union(node.genes, sibling.genes);
			if (asr(data, genes, conditions) >= alpha) {
				children.add(new Node(genes, conditions));
				if (levelNodes.incrementAndGet() > MAX_NODES) break;
			}
		}
		return children;
	}

	private static double asr(double[][] data, int[] genes, int[] conditions) {
		List<Integer> rows = new ArrayList<>(genes.length);
		for (int g: genes) rows.add(g);
		return BiclusterUtils.asr(data, rows, conditions);
	}

	/** Leaves with more than one row that aren't part of another leaf (later leaves first) */
	private List<Node> getBiclusters(List<Node> leaves) {
		List<Node> reversed = new ArrayList<>(leaves);
		Collections.reverse(reversed);
		List<Node> biclusters = new ArrayList<>();
		BiclusterUtils.Kept kept = new BiclusterUtils.Kept(matrix.nRows());
		for (Node leaf: reversed) {
			if (leaf.genes.length < 2) continue;
			if (!kept.containsSuperset(leaf.genes, leaf.conditions)) {
				biclusters.add(leaf);
				kept.add(leaf.genes, leaf.conditions);
			}
		}
		return biclusters;
	}

	/** Union of two sorted arrays, sorted */
	static int[] union(int[] a, int[] b) {
		int[] result = new int[a.length+b.length];
		int i = 0, j = 0, n = 0;
		while (i < a.length || j < b.length) {
			if (j >= b.length || (i < a.length && a[i] < b[j])) result[n++] = a[i++];
			else if (i >= a.length || b[j] < a[i]) result[n++] = b[j++];
			else { result[n++] = a[i++]; j++; }
		}
		return java.util.Arrays.copyOf(result, n);
	}

	/** Intersection of two sorted arrays, sorted */
	static int[] intersection(int[] a, int[] b) {
		int[] result = new int[Math.min(a.length, b.length)];
		int i = 0, j = 0, n = 0;
		while (i < a.length && j < b.length) {
			if (a[i] < b[j]) i++;
			else if (b[j] < a[i]) j++;
			else { result[n++] = a[i++]; j++; }
		}
		return java.util.Arrays.copyOf(result, n);
	}

	private Integer[] makeResults(List<Node> biclusters) {
		List<Integer> numbers = new ArrayList<>();
		List<List<Integer>> rows = new ArrayList<>();
		List<List<Integer>> cols = new ArrayList<>();
		int totalRows = 0;
		int totalCols = 0;
		clusterNodes = new HashMap<Integer,List<Long>>();
		clusterAttrs = new HashMap<Integer,List<String>>();
		for (int k = 0; k < biclusters.size(); k++) {
			Node bicluster = biclusters.get(k);
			int number = k+1;
			List<Integer> genes = java.util.Arrays.stream(bicluster.genes).boxed().collect(Collectors.toList());
			List<Integer> conditions = java.util.Arrays.stream(bicluster.conditions).boxed().collect(Collectors.toList());
			numbers.add(number);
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
