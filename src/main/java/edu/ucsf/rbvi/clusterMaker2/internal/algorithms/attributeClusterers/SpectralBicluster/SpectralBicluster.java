package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.SpectralBicluster;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.cytoscape.group.CyGroup;
import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.CyRow;
import org.cytoscape.model.CyTable;
import org.cytoscape.model.CyTableFactory;
import org.cytoscape.model.CyTableManager;
import org.cytoscape.model.CyTableUtil;
import org.cytoscape.work.ContainsTunables;
import org.cytoscape.work.ProvidesTitle;
import org.cytoscape.work.TaskMonitor;
import org.cytoscape.work.Tunable;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.AbstractAttributeClusterer;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BiclusterUtils;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterViz;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.ui.BiclusterView;
import edu.ucsf.rbvi.clusterMaker2.internal.utils.ModelUtils;

public class SpectralBicluster extends AbstractAttributeClusterer {
	public static String SHORTNAME = "spectralbicluster";
	public static String NAME = "Spectral bi-cluster";
	public static String GROUP_ATTRIBUTE = SHORTNAME+"Group.SUID";

	CyTableManager tableManager = null;
	private CyTableFactory tableFactory = null;

	@Tunable(description="Network to cluster", context="nogui")
	public CyNetwork network = null;

	@ContainsTunables
	public SpectralBiclusterContext context = null;

	private RunSpectralBicluster algorithm = null;

	public SpectralBicluster(SpectralBiclusterContext context, ClusterManager clusterManager) {
		super(clusterManager);
		this.context = context;
		if (network == null)
			network = clusterManager.getNetwork();
		context.setNetwork(network);
		tableManager = clusterManager.getTableManager();
		tableFactory = clusterManager.getTableFactory();
	}

	public String getShortName() {return SHORTNAME;}

	@ProvidesTitle
	public String getName() {return NAME;}

	public ClusterViz getVisualizer() {
		return null;
	}

	@Override
	public void cancel() {
		super.cancel();
		if (algorithm != null) algorithm.cancel();
	}

	@Override
	public List<Class<?>> getResultClasses() {
		return java.util.Arrays.asList(org.cytoscape.work.json.JSONResult.class, String.class);
	}

	@Override
	public <R> R getResults(Class<? extends R> type) {
		if (algorithm == null || algorithm.getClusterNodes() == null)
			return BiclusterUtils.getResults(type, network, null, null);
		return BiclusterUtils.getResults(type, network, algorithm.getClusterNodes(), algorithm.getClusterAttrs());
	}

	public void run(TaskMonitor monitor) {
		this.monitor = monitor;
		monitor.setTitle("Performing "+getName());
		List<String> nodeAttributeList = context.attributeList.getNodeAttributeList();
		String edgeAttribute = context.attributeList.getEdgeAttribute();

		clusterAttributeName = "Spectral_Bicluster";

		if (nodeAttributeList == null && edgeAttribute == null) {
			monitor.showMessage(TaskMonitor.Level.ERROR, "Must select either one edge column or two or more node columns");
			return;
		}

		if (nodeAttributeList != null && nodeAttributeList.size() > 0 && edgeAttribute != null) {
			monitor.showMessage(TaskMonitor.Level.ERROR, "Can't have both node and edge columns selected");
			return;
		}

		if (context.selectedOnly && CyTableUtil.getNodesInState(network, CyNetwork.SELECTED, true).size() < 3) {
			monitor.showMessage(TaskMonitor.Level.ERROR, "Must have at least three nodes to cluster");
			return;
		}

		createGroups = context.createGroups;

		if (nodeAttributeList != null && nodeAttributeList.size() > 0)
			Collections.sort(nodeAttributeList);

		String[] attributeArray;
		if (nodeAttributeList != null && nodeAttributeList.size() > 0) {
			attributeArray = new String[nodeAttributeList.size()];
			int i = 0;
			for (String attr: nodeAttributeList) { attributeArray[i++] = "node."+attr; }
		} else {
			attributeArray = new String[1];
			attributeArray[0] = "edge."+edgeAttribute;
		}

		monitor.setStatusMessage("Initializing");
		resetAttributes(network, SHORTNAME);

		algorithm = new RunSpectralBicluster(network, attributeArray, monitor, context);
		monitor.setStatusMessage("Clustering nodes");
		Integer[] rowOrder = algorithm.cluster(false);
		if (rowOrder == null || cancelled) return;

		CyMatrix biclusterMatrix = algorithm.getBiclusterMatrix();

		// The heat map lists each node once, grouped by row cluster, and each column once,
		// grouped by column cluster, so the biclusters show as a checkerboard
		int[] rowClusters = algorithm.getRowClustersArray();
		attrList = new ArrayList<String>(rowClusters.length);
		for (int row = 0; row < rowClusters.length; row++)
			attrList.add(biclusterMatrix.getRowLabel(row)+"\t"+rowClusters[row]);
		params = context.getParams();
		createBiclusterGroups(algorithm.getClusterNodes());
		updateAttributes(network, SHORTNAME, rowOrder, attributeArray, attrList, biclusterMatrix);
		ModelUtils.createAndSetLocal(network, network, ClusterManager.CLUSTER_ATTR_ATTRIBUTE,
		                             BiclusterUtils.clusterHeaders(algorithm.getColClustersArray(),
		                                                           biclusterMatrix.getColumnLabels()),
		                             List.class, String.class);
		updateParams(network, params);

		createBiclusterTable(algorithm.getClusterNodes(), algorithm.getClusterAttrs());

		monitor.showMessage(TaskMonitor.Level.INFO, "Found "+algorithm.getClusterNodes().size()+" biclusters");

		if (context.showUI) {
			insertTasksAfterCurrentTask(new BiclusterView(clusterManager));
		}
	}

	protected void createBiclusterGroups(Map<Integer, List<Long>> clusterNodes) {
		List<Long> groupList = new ArrayList<Long>();
		if (createGroups) {
			for (Integer bicluster: clusterNodes.keySet()) {
				List<CyNode> nodeList = new ArrayList<CyNode>();
				for (Long suid: clusterNodes.get(bicluster))
					nodeList.add(network.getNode(suid));
				CyGroup group = clusterManager.createGroup(network, clusterAttributeName+"_"+bicluster,
				                                           nodeList, null, true);
				if (group != null)
					groupList.add(group.getGroupNode().getSUID());
			}
		}

		ModelUtils.createAndSetLocal(network, network, GROUP_ATTRIBUTE, groupList, List.class, Long.class);
		ModelUtils.createAndSetLocal(network, network, ClusterManager.CLUSTER_TYPE_ATTRIBUTE,
		                             getShortName(), String.class, null);
		ModelUtils.createAndSetLocal(network, network, ClusterManager.CLUSTER_ATTRIBUTE,
		                             clusterAttributeName, String.class, null);
		if (params != null)
			ModelUtils.createAndSetLocal(network, network, ClusterManager.CLUSTER_PARAMS_ATTRIBUTE,
		                               params, List.class, String.class);
	}

	/** Save each node's biclusters, and each bicluster's columns, in tables of their own */
	public void createBiclusterTable(Map<Integer, List<Long>> clusterNodes, Map<Integer, List<String>> clusterAttrs) {
		CyTable networkTable = network.getTable(CyNetwork.class, CyNetwork.LOCAL_ATTRS);
		String nodeTableColumn = clusterAttributeName + "_NodeTable.SUID";
		String attrTableColumn = clusterAttributeName + "_AttrTable.SUID";
		CyTable nodeTable = null;
		CyTable attrTable = null;

		Long nodeTableSUID = networkTable.getColumn(nodeTableColumn) == null ? null :
		                     network.getRow(network).get(nodeTableColumn, Long.class);
		if (nodeTableSUID != null)
			nodeTable = tableManager.getTable(nodeTableSUID);
		if (nodeTable == null) {
			if (networkTable.getColumn(nodeTableColumn) == null)
				network.getDefaultNetworkTable().createColumn(nodeTableColumn, Long.class, false);
			nodeTable = tableFactory.createTable(clusterAttributeName + "_NodeTable", "Node.SUID", Long.class, true, true);
			nodeTable.createListColumn("Bicluster List", Integer.class, false);
		}

		Long attrTableSUID = networkTable.getColumn(attrTableColumn) == null ? null :
		                     network.getRow(network).get(attrTableColumn, Long.class);
		if (attrTableSUID != null)
			attrTable = tableManager.getTable(attrTableSUID);
		if (attrTable == null) {
			if (networkTable.getColumn(attrTableColumn) == null)
				network.getDefaultNetworkTable().createColumn(attrTableColumn, Long.class, false);
			attrTable = tableFactory.createTable(clusterAttributeName + "_AttrTable", "BiCluster Number", Integer.class, true, true);
			attrTable.createListColumn("Bicluster Attribute List", String.class, false);
		}

		Map<Long,List<Integer>> biclusterList = new HashMap<Long,List<Integer>>();
		for (Integer cluster: clusterNodes.keySet())
			for (Long node: clusterNodes.get(cluster))
				biclusterList.computeIfAbsent(node, k -> new ArrayList<Integer>()).add(cluster);

		for (Long node: biclusterList.keySet()) {
			CyRow row = nodeTable.getRow(node);
			row.set("Bicluster List", biclusterList.get(node));
		}
		for (Integer cluster: clusterAttrs.keySet()) {
			CyRow row = attrTable.getRow(cluster);
			row.set("Bicluster Attribute List", clusterAttrs.get(cluster));
		}

		network.getRow(network).set(nodeTableColumn, nodeTable.getSUID());
		network.getRow(network).set(attrTableColumn, attrTable.getSUID());
		tableManager.addTable(nodeTable);
		tableManager.addTable(attrTable);
	}
}
