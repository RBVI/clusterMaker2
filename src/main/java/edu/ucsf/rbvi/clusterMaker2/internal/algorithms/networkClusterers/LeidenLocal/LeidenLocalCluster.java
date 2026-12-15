package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.LeidenLocal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.cytoscape.model.CyEdge;
import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.CyTableUtil;
import org.cytoscape.work.ContainsTunables;
import org.cytoscape.work.ProvidesTitle;
import org.cytoscape.work.TaskMonitor;
import org.cytoscape.work.Tunable;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.AbstractClusterResults;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.NodeCluster;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.AbstractNetworkClusterer;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.ui.NewNetworkView;

/**
 * Leiden clustering that runs in Cytoscape, instead of on a server
 */
public class LeidenLocalCluster extends AbstractNetworkClusterer {
	public static final String NAME = "Leiden Clusterer";
	public static final String SHORTNAME = "leidenlocal";
	public static final String GROUP_ATTRIBUTE = "__LeidenLocalGroups.SUID";

	@Tunable(description="Network to cluster", context="nogui")
	public CyNetwork network = null;

	@ContainsTunables
	public LeidenLocalContext context = null;

	public LeidenLocalCluster(LeidenLocalContext context, ClusterManager manager) {
		super(manager);
		this.context = context;
		if (network == null)
			network = clusterManager.getNetwork();
		context.setNetwork(network);
	}

	@Override
	public String getShortName() { return SHORTNAME; }

	@Override
	@ProvidesTitle
	public String getName() { return NAME; }

	@Override
	public void run(TaskMonitor monitor) {
		monitor.setTitle("Performing Leiden clustering");
		this.monitor = monitor;
		if (network == null)
			network = clusterManager.getNetwork();
		context.setNetwork(network);

		NodeCluster.init();
		clusterAttributeName = context.getClusterAttribute();
		createGroups = context.advancedAttributes.createGroups;

		if (!(context.resolution_parameter >= 0.0) || !(context.beta >= 0.0) || context.n_iterations < 1)
			throw new IllegalArgumentException(
				"The resolution and beta can't be negative, and there must be at least 1 iteration");

		List<CyNode> nodes = context.selectedOnly ? 
			CyTableUtil.getNodesInState(network, CyNetwork.SELECTED, true) : network.getNodeList();
		if (nodes.isEmpty())
			throw new IllegalArgumentException("There aren't any nodes to cluster");

		RunLeiden leiden = makeLeiden(nodes);
		monitor.showMessage(TaskMonitor.Level.INFO, "Clustering...");
		int[] membership = leiden.run(context.n_iterations);
		if (membership == null || canceled) return;

		List<NodeCluster> clusters = new ArrayList<>();
		for (int i = 0; i < membership.length; i++) {
			while (clusters.size() <= membership[i]) clusters.add(new NodeCluster());
			clusters.get(membership[i]).add(nodes.get(i));
		}
		monitor.showMessage(TaskMonitor.Level.INFO, 
		                    String.format("Found %d clusters after %d iterations.  The modularity is %.4f", 
		                                  clusters.size(), leiden.getIterations(), leiden.getModularity(membership)));

		params = new ArrayList<>(Arrays.asList(
			"dataAttribute="+context.getattribute().getSelectedValue(), 
			"objective_function="+context.objective_function.getSelectedValue(),
			"resolution_parameter="+context.resolution_parameter, 
			"beta="+context.beta, "n_iterations="+context.n_iterations, "seed="+context.seed));

		// Remove any leftover groups from previous runs
		removeGroups(network, GROUP_ATTRIBUTE);
		createGroups(network, clusters, GROUP_ATTRIBUTE);

		results = new AbstractClusterResults(network, clusters);
		monitor.showMessage(TaskMonitor.Level.INFO, "Leiden results:\n"+results);

		if (context.vizProperties.showUI) {
			monitor.showMessage(TaskMonitor.Level.INFO, "Creating network");
			insertTasksAfterCurrentTask(new NewNetworkView(network, clusterManager, true,
			                                               context.vizProperties.restoreEdges,
			                                               !context.selectedOnly));
		}
	}

	private RunLeiden makeLeiden(List<CyNode> nodes) {
		Map<CyNode, Integer> indices = new HashMap<>();
		for (CyNode node: nodes) indices.put(node, indices.size());

		String attribute = context.getattribute().getSelectedValue();
		boolean weighted = attribute != null && network.getDefaultEdgeTable().getColumn(attribute) != null;

		List<CyEdge> edges = network.getEdgeList();
		int[] sources = new int[edges.size()];
		int[] targets = new int[edges.size()];
		double[] weights = new double[edges.size()];
		int count = 0;
		int unused = 0;
		for (CyEdge edge: edges) {
			Integer source = indices.get(edge.getSource());
			Integer target = indices.get(edge.getTarget());
			if (source == null || target == null) continue;
			double weight = 1.0;
			if (weighted) {
				Object value = network.getRow(edge).getRaw(attribute);
				weight = value instanceof Number ? ((Number)value).doubleValue() : 0.0;
			}
			if (!(weight > 0.0) || Double.isInfinite(weight)) {
				unused++;
				continue;
			}
			sources[count] = source;
			targets[count] = target;
			weights[count++] = weight;
		}
		if (unused > 0)
			monitor.showMessage(TaskMonitor.Level.WARN, 
			                    unused+" edges weren't used because they don't have a positive weight");
		if (count == 0)
			throw new IllegalArgumentException("There aren't any edges to use");
		return new RunLeiden(nodes.size(), Arrays.copyOf(sources, count), Arrays.copyOf(targets, count),
		                     Arrays.copyOf(weights, count), 
		                     LeidenLocalContext.MODULARITY.equals(context.objective_function.getSelectedValue()),
		                     context.resolution_parameter, context.beta, context.seed, () -> canceled);
	}

	@Override
	public void cancel() {
		canceled = true;
	}
}
