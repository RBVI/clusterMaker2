package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hdbscan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.work.ContainsTunables;
import org.cytoscape.work.ProvidesTitle;
import org.cytoscape.work.TaskMonitor;
import org.cytoscape.work.Tunable;
import org.cytoscape.work.json.JSONResult;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.AbstractAttributeClusterer;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterViz;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.api.DistanceMetric;
import edu.ucsf.rbvi.clusterMaker2.internal.ui.KnnView;
import edu.ucsf.rbvi.clusterMaker2.internal.utils.ModelUtils;

public class HDBSCAN extends AbstractAttributeClusterer {
	public static String SHORTNAME = "hdbscan";
	public static String NAME = "HDBSCAN cluster";
	// The first of these is set by createGroups
	static final String CLUSTER_COLUMN = SHORTNAME+" Cluster";
	static final String PROBABILITY_COLUMN = SHORTNAME+" Probability";

	@Tunable(description="Network to cluster", context="nogui")
	public CyNetwork network = null;

	@ContainsTunables
	public HDBSCANContext context = null;

	private List<String> nodeOrder = null;

	public HDBSCAN(HDBSCANContext context, ClusterManager clusterManager) {
		super(clusterManager);
		this.context = context;
		if (network == null)
			network = clusterManager.getNetwork();
		context.setNetwork(network);
	}

	public String getShortName() {return SHORTNAME;}

	@ProvidesTitle
	public String getName() {return NAME;}

	public ClusterViz getVisualizer() {
		return null;
	}

	public void run(TaskMonitor monitor) {
		this.monitor = monitor;
		monitor.setTitle("Performing "+getName());
		context.setNetwork(network);

		List<String> columns = context.attributeList.getNodeAttributeList();
		if (columns == null) {
			monitor.showMessage(TaskMonitor.Level.ERROR, "Must select at least one node column");
			return;
		}
		checkChoices(context.selection, context.metric);
		if (context.minClusterSize < 2) {
			monitor.showMessage(TaskMonitor.Level.ERROR, "The minimum cluster size must be at least 2");
			return;
		}
		if (context.minSamples < 0) {
			monitor.showMessage(TaskMonitor.Level.ERROR, "The minimum samples can't be negative");
			return;
		}

		columns = new ArrayList<>(columns);
		Collections.sort(columns);
		String[] attributeArray = new String[columns.size()];
		for (int i = 0; i < attributeArray.length; i++)
			attributeArray[i] = "node."+columns.get(i);

		CyMatrix matrix = CyMatrixFactory.makeSmallMatrix(network, attributeArray, context.selectedOnly, true, false, false);
		int minSamples = context.getMinSamples();
		if (matrix.nRows() < Math.max(minSamples, context.minClusterSize)) {
			monitor.showMessage(TaskMonitor.Level.ERROR, "Only "+matrix.nRows()+" nodes have values in these columns, "+
			                    "which is fewer than the minimum cluster size or samples");
			return;
		}

		monitor.setStatusMessage("Clustering "+matrix.nRows()+" nodes");
		DistanceMetric metric = context.metric.getSelectedValue();
		RunHDBSCAN algorithm = new RunHDBSCAN(matrix.nRows(), (i, j) -> metric.getMetric(matrix, matrix, i, j),
		                                      context.minClusterSize, minSamples, 
		                                      HDBSCANContext.LEAF.equals(context.selection.getSelectedValue()),
		                                      () -> cancelled, monitor::setProgress);
		if (!algorithm.run()) return;

		// Nodes that are noise don't get a value, so remove any from the last time
		resetAttributes(network, SHORTNAME);
		ModelUtils.deleteColumnLocal(network, CyNode.class, CLUSTER_COLUMN);
		ModelUtils.deleteColumnLocal(network, CyNode.class, PROBABILITY_COLUMN);

		int nClusters = algorithm.getNClusters();
		if (nClusters == 0) {
			monitor.showMessage(TaskMonitor.Level.WARN, "All of the nodes are noise.  "+
			                    "A smaller minimum cluster size or minimum samples might find some clusters");
			return;
		}

		int[] clusters = algorithm.getLabels();
		createGroups = context.createGroups;
		createGroups(network, matrix, nClusters, clusters, SHORTNAME);

		// The order has to match the list of clusters, which doesn't include the noise
		List<Integer> order = new ArrayList<>();
		for (int cluster = 0; cluster < nClusters; cluster++) {
			for (int row = 0; row < clusters.length; row++) {
				if (clusters[row] != cluster) continue;
				order.add(row);
				ModelUtils.createAndSetLocal(network, matrix.getRowNode(row), PROBABILITY_COLUMN, 
				                             algorithm.getProbabilities()[row], Double.class, null);
			}
		}
		Integer[] rowOrder = order.toArray(new Integer[0]);
		updateAttributes(network, SHORTNAME, rowOrder, attributeArray, getAttributeList(), matrix);
		updateParams(network, context.getParams());
		nodeOrder = getOrder(rowOrder, matrix);

		monitor.showMessage(TaskMonitor.Level.INFO, "Found "+nClusters+" clusters with "+rowOrder.length+" nodes.  "+
		                    (clusters.length-rowOrder.length)+" nodes are noise");

		if (context.showUI)
			insertTasksAfterCurrentTask(new KnnView(clusterManager));
	}

	@SuppressWarnings("unchecked")
	@Override
	public <R> R getResults(Class<? extends R> requestedType) {
		List<String> clusters = getAttributeList();
		if (requestedType.equals(Map.class)) {
			if (nodeOrder == null) return (R)Collections.emptyMap();
			return (R)getMapResults(nodeOrder, clusters, null, null, null, null);
		} else if (requestedType.equals(JSONResult.class)) {
			if (nodeOrder == null) return (R)(JSONResult)() -> "{}";
			return (R)getJSONResults(nodeOrder, clusters, null, null, null, null);
		} else if (requestedType.equals(String.class)) {
			if (nodeOrder == null) return (R)"No clusters found";
			return (R)getStringResults(nodeOrder, clusters, null, null, null, null);
		}
		return (R)"";
	}
}
