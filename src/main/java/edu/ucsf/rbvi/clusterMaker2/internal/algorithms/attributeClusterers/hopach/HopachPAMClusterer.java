package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hopach;

import org.cytoscape.work.json.JSONResult;
import java.util.Map;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import javax.swing.JPanel;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyTableUtil;
import org.cytoscape.work.ContainsTunables;
import org.cytoscape.work.ProvidesTitle;
import org.cytoscape.work.TaskMonitor;
import org.cytoscape.work.Tunable;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.AbstractAttributeClusterer;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hopach.types.SplitCost;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.pam.PAMContext;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.pam.RunPAM;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.numeric.SummaryMethod;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.ui.KnnView;

public class HopachPAMClusterer extends AbstractAttributeClusterer {
	private List<String> nodeOrder = null;
	private List<String> nodeList = null;
	public static final String SHORTNAME="hopach";
	public static final String NAME="HOPACH-PAM cluster";
	
	
	@Tunable (description="Network to cluster", context="nogui")
	public CyNetwork network = null;
	
	@ContainsTunables
	public HopachPAMContext context = null;
	
	public HopachPAMClusterer(HopachPAMContext context, ClusterManager clusterManager) {
		super(clusterManager);
		this.context = context;
		if (network == null)
			network=clusterManager.getNetwork();
		context.setNetwork(network);
	}

	public String getShortName() {
		return SHORTNAME;
	}

	@ProvidesTitle
	public String getName() {
		return NAME;
	}

	@Override
	public void run(TaskMonitor monitor) {
		this.monitor = monitor;
		monitor.setTitle("Performing "+getName());
		List<String> nodeAttributeList = context.attributeList.getNodeAttributeList();
		
		
		// sanity check of parameters
		if (nodeAttributeList == null) {
			monitor.showMessage(TaskMonitor.Level.ERROR, "Must select either one edge column or two or more node columns");
			return;
		}

		if (context.selectedOnly && CyTableUtil.getNodesInState(network, CyNetwork.SELECTED, true).size() < 3) {
			monitor.showMessage(TaskMonitor.Level.ERROR,"Must have at least three nodes to cluster");
			return;
		}

		setDistanceMetric(context.metric, true);

		createGroups = context.createGroups;

		if (nodeAttributeList != null && nodeAttributeList.size() > 0) {
			// To make debugging easier, sort the attribute list
			Collections.sort(nodeAttributeList);
		}
		
		// Get our attributes we're going to use for the cluster
		String[] attributeArray;
		attributeArray = new String[nodeAttributeList.size()];
		int i = 0;
		for (String attr: nodeAttributeList) { attributeArray[i++] = "node."+attr; }


		monitor.setStatusMessage("Initializing");
		// System.out.println("Initializing");

		resetAttributes(network, SHORTNAME);

		RunHopachPAM algo = 
			new RunHopachPAM(network, attributeArray, distanceMetric, monitor, context, this);
		algo.setSelectedOnly(context.selectedOnly);
		algo.setParameters(context.splitCost.getSelectedValue(), 
					       context.summaryMethod.getSelectedValue(), 
					       context.maxLevel.getValue(), context.K.getValue(), context.L.getValue(), 
					       context.forceInitSplit, context.minCostReduction.getValue());

	/*	
		algo.setCreateGroups(createGroups);
		algo.setIgnoreMissing(true);
		algo.setSelectedOnly(selectedOnly);
		algo.setDebug(debug);
		algo.setUseSilhouette(useSilhouette);
		algo.setClusterInterface(this);
		algo.setParameters(splitCost, summaryMethod, maxLevel, K, L, forceInitSplit, minCostReduction);
	*/	
		String resultsString = getName() + " results:";
		
		int nIterations = 0;
		
		// Cluster the attributes
		if (context.clusterAttributes && attributeArray.length > 1) {
			monitor.setStatusMessage("Clustering attributes");
			Integer[] rowOrder = algo.cluster(clusterManager, 0,  nIterations,  true, getShortName(), 
			                                  context.kcontext, false);
			updateAttributes(network, SHORTNAME, rowOrder, attributeArray, algo.getAttributeList(),
					algo.getMatrix());

		}
		
		// Cluster the nodes
		monitor.setStatusMessage("Clustering nodes");
		Integer[] rowOrder = algo.cluster(clusterManager, 0, nIterations, false, getShortName(), 
		                                  context.kcontext, createGroups);
		updateAttributes(network, SHORTNAME, rowOrder, attributeArray, algo.getAttributeList(),
				algo.getMatrix());
		nodeOrder = getOrder(rowOrder, algo.getMatrix());
		nodeList = algo.getAttributeList();

		if (context.showUI)
			insertTasksAfterCurrentTask(new KnnView(clusterManager));
	}

	@Override
	public List<Class<?>> getResultClasses() {
		return Arrays.asList(JSONResult.class, String.class, Map.class);
	}

	@SuppressWarnings("unchecked")
	@Override
	public <R> R getResults(Class<? extends R> requestedType) {
		if (requestedType.equals(Map.class))
			return (R)getMapResults(nodeOrder, nodeList, null, null, null, null);
		else if (requestedType.equals(String.class))
			return (R)getStringResults(nodeOrder, nodeList, null, null, null, null);
		else if (requestedType.equals(JSONResult.class))
			return (R)getJSONResults(nodeOrder, nodeList, null, null, null, null);
		return (R)"";
	}
}
