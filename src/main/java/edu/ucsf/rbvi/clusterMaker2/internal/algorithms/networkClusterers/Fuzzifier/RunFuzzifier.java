package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.Fuzzifier;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.lang.Math;
import java.util.stream.IntStream;

import org.cytoscape.model.CyColumn;
import org.cytoscape.model.CyEdge;
import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.CyNetworkManager;
import org.cytoscape.model.CyRow;
import org.cytoscape.model.CyTable;
import org.cytoscape.work.Tunable;
import org.cytoscape.work.TunableHandler;
import org.cytoscape.group.*;
import org.cytoscape.work.TaskMonitor;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.FuzzyNodeCluster;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.NodeCluster;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.DistanceMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.ColtMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;

import cern.colt.function.tdouble.IntIntDoubleFunction;
import cern.colt.list.tdouble.DoubleArrayList;
import cern.colt.list.tint.IntArrayList;
import cern.colt.matrix.tdouble.DoubleFactory2D;
import cern.colt.matrix.tdouble.DoubleMatrix1D;
import cern.colt.matrix.tdouble.DoubleMatrix2D;

/**
 * Run Fuzzifier has the actual implementation of the fuzzifier algorithm
 * The algorithm calculates the fuzzy nature of nodes with respect to existing clusters
 * by the ratio of distance of a node from the centroid of a cluster over the sum of distances from centroids of all the clusters
 * @author Abhiraj
 *
 */

public class RunFuzzifier {

	HashMap<String,List<CyNode>> groupMap = null;

	private List<NodeCluster> clusters = null;
	private int number_clusters;
	private List<CyNode> nodeList= null;
	private boolean canceled = false;
	private TaskMonitor monitor;
	public final static String GROUP_ATTRIBUTE = "__FuzzifierGroups";
	protected int clusterCount = 0;
	private boolean createMetaNodes = false;
	private CyMatrix distanceMatrix = null;
	//private Matrix data = null;
	double [][] clusterMemberships = null;
	double membershipThreshold = 0;
	private boolean debug = false;
	private int nThreads = Runtime.getRuntime().availableProcessors()-1;
  private Map<CyNode, Integer> baseMembership;

	public RunFuzzifier (List<NodeCluster> clusters, CyMatrix distanceMatrix, int cClusters,
			 double membershipThreshold, int maxThreads, TaskMonitor monitor ){

		this.clusters = clusters;
		this.distanceMatrix = distanceMatrix;
		this.number_clusters = cClusters;
		this.monitor = monitor;
		this.membershipThreshold = membershipThreshold;


		if (maxThreads > 0)
			nThreads = maxThreads;
		else
			nThreads = Runtime.getRuntime().availableProcessors()-1;

		monitor.showMessage(TaskMonitor.Level.INFO,"Membership Threshold = "+membershipThreshold);
		monitor.showMessage(TaskMonitor.Level.INFO,"Threads = "+nThreads);
		//monitor.showMessage(TaskMonitor.Level.INFO,"Matrix info: = "+distanceMatrix.printMatrixInfo(matrix));
		monitor.showMessage(TaskMonitor.Level.INFO,"Number of Clusters = "+number_clusters);

    // Create a map to record each node's membership
    this.baseMembership = new HashMap<>();
    for (NodeCluster c: clusters) {
      Integer clusterNumber = c.getClusterNumber()-1;
      for (CyNode n: c) {
        baseMembership.put(n, clusterNumber);
      }
    }

	}

	public void cancel () { canceled = true; }

	public void setDebug(boolean debug) { this.debug = debug; }

	/**
	 * The method run has the actual implementation of the fuzzifier code
	 * @param monitor, Task monitor for the process
	 * @return List of FuzzyNodeCLusters
	 */

	public List<FuzzyNodeCluster> run(CyNetwork network, FuzzifierContext context, TaskMonitor monitor){

    /**
     * Algorithm (transcoded from the R usedist package's dist_to_centroids method:
     *   Given the matrix distMatrix:
     *       d2 = distMatrix ** 2
     *       group_items = list of nodes in each cluster
     *       group_sizes = sizes of each cluster
     *       group_d2s = list of subportions of the d2 for each cluster
     *       within_group_sums = list of sums for each group_d2s
     *       foreach node:
     *           foreach group:
     *               idx1 = group_items[group]
     *               n1 = group_sizes[group]
     *               sum1 = winthin_group_sums[group]
     *               sum12 = sum(d2[idx1, node]) # Note: idx1 is a vector
     *               term1 = sum1 / n1**2
     *               term12 = sum12 / n1
     *               result_squared = term12 - term1
     *               dist[node, group] = sqrt(result_sqared)
     *
     * Only the non-zero entries of the matrix (the edges) are read.  A node can only be closer
     * than 0 to a group's centroid if sum12 > 0, i.e. if it has an edge to the group, so the
     * other groups are left out.  The entries are added in the same order as before (members in
     * cluster order, groups in number order), so the results don't change.
     */

		long startTime = System.currentTimeMillis();
		int nelements = distanceMatrix.nRows();
		nodeList = distanceMatrix.getRowNodes();
		int max_cluster = Math.max(NodeCluster.getMaxClusterNumber(), number_clusters);

		monitor.showMessage(TaskMonitor.Level.INFO, "Calculating distances");

		Map<CyNode, Integer> nodeIndex = new HashMap<>(nelements*2);
		for (int i = 0; i < nelements; i++)
			nodeIndex.put(nodeList.get(i), i);

		// The group each node is in, and its position in that group (the order members are added in)
		int[] groupOf = new int[nelements];
		int[] positionOf = new int[nelements];
		Arrays.fill(groupOf, -1);
		int[] group_sizes = new int[max_cluster];
		int[][] members = new int[max_cluster][];
		for (NodeCluster cluster: clusters) {
			int group = cluster.getClusterNumber()-1;
			int[] m = new int[cluster.size()];
			int n = 0;
			for (CyNode node: cluster) {
				Integer index = nodeIndex.get(node);
				if (index == null) continue; // Not in the matrix (e.g. not selected)
				groupOf[index] = group;
				positionOf[index] = n;
				m[n++] = index;
			}
			members[group] = Arrays.copyOf(m, n);
			group_sizes[group] = n;
		}

		// The squared non-zero values of each row, sorted by the group and position of their column
		int[][] rowColumns = new int[nelements][];
		double[][] rowValues = new double[nelements][];
		getSortedRows(groupOf, positionOf, rowColumns, rowValues);
		if (canceled) return null;

		// For each cluster, sum up the squared distances between its members
		double[] within_group_sums = new double[max_cluster];
		for (int group = 0; group < max_cluster; group++) {
			if (members[group] == null) continue;
			double sum = 0.0d;
			for (int a: members[group]) {
				int[] cols = rowColumns[a];
				double[] vals = rowValues[a];
				for (int k = 0; k < cols.length; k++) {
					int b = cols[k];
					if (groupOf[b] == group && positionOf[b] > positionOf[a])
						sum += vals[k];
				}
			}
			within_group_sums[group] = sum;
		}

		// For each node, the distance to the centroid of each group it has an edge to, then the
		// proportional membership: the distances normalized so that they sum to 1.0
		int[][] nodeGroups = new int[nelements][];
		double[][] nodeMemberships = new double[nelements][];
		IntStream.range(0, nelements).parallel().forEach(node -> {
			if (canceled) return;
			int[] cols = rowColumns[node];
			double[] vals = rowValues[node];
			int[] groups = new int[cols.length];
			double[] distances = new double[cols.length];
			int count = 0;
			int k = 0;
			while (k < cols.length) {
				int group = groupOf[cols[k]];
				double sum12 = 0.0d;
				for (; k < cols.length && groupOf[cols[k]] == group; k++)
					sum12 += vals[k];
				if (group < 0) continue;
				int n1 = group_sizes[group];
				double sum1 = within_group_sums[group];
				if (sum1 == 0.0d)
					continue;
				double term1 = sum1 / Math.pow(n1, 2);
				double term12 = sum12 / n1;
				double result_squared = term12 - term1;
				if (result_squared > 0.0d) {
					groups[count] = group;
					distances[count++] = Math.sqrt(result_squared);
				}
			}
			double sum = 0.0d;
			for (int i = 0; i < count; i++)
				sum += distances[i];
			for (int i = 0; i < count; i++)
				distances[i] = distances[i]/sum;
			nodeGroups[node] = Arrays.copyOf(groups, count);
			nodeMemberships[node] = Arrays.copyOf(distances, count);
		});
		if (canceled) return null;

		long algTime = System.currentTimeMillis()-startTime;
		System.out.println("Algorithm took "+((double)algTime)/1000.0+" seconds");

		monitor.showMessage(TaskMonitor.Level.INFO, "Making cluster map");

		// Adding the nodes which have memberships greater than the threshold to fuzzy node clusters
		List<List<CyNode>> fuzzyNodeLists = new ArrayList<>(max_cluster);
		List<HashMap<CyNode, Double>> membershipMaps = new ArrayList<>(max_cluster);
		for (int i = 0; i < max_cluster; i++) {
			fuzzyNodeLists.add(new ArrayList<CyNode>());
			membershipMaps.add(new HashMap<CyNode, Double>());
		}
		for (int node_index = 0; node_index < nelements; node_index++) {
			CyNode node = nodeList.get(node_index);
			Integer base = baseMembership.get(node);
			for (int k = 0; k < nodeGroups[node_index].length; k++) {
				int group = nodeGroups[node_index][k];
				double v = nodeMemberships[node_index][k];
				// Members of the base cluster are always part of this fuzzy cluster
				if (v > membershipThreshold || (base != null && base == group)) {
					fuzzyNodeLists.get(group).add(node);
					membershipMaps.get(group).put(node, v);
				}
			}
		}

		List<FuzzyNodeCluster> fuzzyClusters = new ArrayList<FuzzyNodeCluster>();
		for (int i = 0 ; i < max_cluster; i++) {
			if (fuzzyNodeLists.get(i).size() < context.minClusterSize) 
				continue;

			FuzzyNodeCluster fCluster = new FuzzyNodeCluster(fuzzyNodeLists.get(i), membershipMaps.get(i));
			fCluster.setClusterNumber(i+1); // This will number this the same as the corresponding source cluster
			fuzzyClusters.add(fCluster);
		}

		long totalTime = System.currentTimeMillis()-startTime;
		System.out.println("Total time: "+((double)totalTime)/1000.0+" seconds");

		return fuzzyClusters;
	}

	/**
	 * Get the squared non-zero values of each row of the distance matrix, with their columns,
	 * sorted by the group of the column and then the column's position in that group.  Columns
	 * that aren't in a group come first.
	 */
	private void getSortedRows(int[] groupOf, int[] positionOf, int[][] rowColumns, double[][] rowValues) {
		int nelements = rowColumns.length;
		int[] rowCounts = new int[nelements];
		IntArrayList rowList = new IntArrayList();
		IntArrayList columnList = new IntArrayList();
		DoubleArrayList valueList = new DoubleArrayList();
		if (distanceMatrix instanceof ColtMatrix && !((ColtMatrix)distanceMatrix).isIndexed()) {
			// Sparse: only look at the values that were set.  (getNonZeros() would look at every cell.)
			((ColtMatrix)distanceMatrix).getColtMatrix().forEachNonZero((row, col, v) -> {
				synchronized (rowList) {
					rowList.add(row); columnList.add(col); valueList.add(v);
				}
				return v; // Unchanged
			});
		} else {
			for (int row = 0; row < nelements; row++) {
				for (int col = 0; col < distanceMatrix.nColumns(); col++) {
					double v = distanceMatrix.doubleValue(row, col);
					if (v != 0.0d) {
						rowList.add(row); columnList.add(col); valueList.add(v);
					}
				}
			}
		}

		int nValues = rowList.size();
		for (int i = 0; i < nValues; i++)
			rowCounts[rowList.getQuick(i)]++;
		for (int row = 0; row < nelements; row++) {
			rowColumns[row] = new int[rowCounts[row]];
			rowValues[row] = new double[rowCounts[row]];
			rowCounts[row] = 0;
		}
		for (int i = 0; i < nValues; i++) {
			int row = rowList.getQuick(i);
			int k = rowCounts[row]++;
			rowColumns[row][k] = columnList.getQuick(i);
			double v = valueList.getQuick(i);
			rowValues[row][k] = v*v;
		}

		Comparator<Integer> order = Comparator.<Integer>comparingInt(c -> groupOf[c]).thenComparingInt(c -> positionOf[c]);
		IntStream.range(0, nelements).parallel().forEach(row -> {
			int[] cols = rowColumns[row];
			double[] vals = rowValues[row];
			Integer[] sorted = new Integer[cols.length];
			for (int k = 0; k < cols.length; k++) sorted[k] = k;
			Arrays.sort(sorted, (a, b) -> order.compare(cols[a], cols[b]));
			int[] newCols = new int[cols.length];
			double[] newVals = new double[cols.length];
			for (int k = 0; k < cols.length; k++) {
				newCols[k] = cols[sorted[k]];
				newVals[k] = vals[sorted[k]];
			}
			rowColumns[row] = newCols;
			rowValues[row] = newVals;
		});
	}

	/**
	 * Creates a Map from nodes to their respective membership arrays
	 * 
	 * @param membershipArray A double array of membership values
	 * @return membershipHM  A map from CyNodes to array of membership values 
	 */
	public HashMap <CyNode, double[]> createMembershipMap(double[][] membershipArray){

		HashMap<CyNode, double[]> membershipHM = new HashMap<CyNode, double[]>();
		for ( int i = 0; i<nodeList.size(); i++){
			membershipHM.put(nodeList.get(i), membershipArray[i]);
		}

		return membershipHM;
	}
}
