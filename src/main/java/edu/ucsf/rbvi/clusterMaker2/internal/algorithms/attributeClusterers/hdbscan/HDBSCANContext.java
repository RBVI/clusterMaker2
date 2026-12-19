package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hdbscan;

import java.util.ArrayList;
import java.util.List;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.work.ContainsTunables;
import org.cytoscape.work.Tunable;
import org.cytoscape.work.util.ListSingleSelection;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.AttributeList;
import edu.ucsf.rbvi.clusterMaker2.internal.api.DistanceMetric;

public class HDBSCANContext {
	static final String STABLE = "Most stable clusters";
	static final String LEAF = "Smallest clusters";

	CyNetwork network;

	@Tunable(description="Minimum cluster size", 
	         longDescription="The smallest number of nodes that can be a cluster.  Smaller groups are treated as noise.",
	         exampleStringValue="5",
	         tooltip="Groups with fewer nodes than this are treated as noise",
	         groups={"HDBSCAN Parameters"}, gravity=1.0)
	public int minClusterSize = 5;

	@Tunable(description="Minimum samples (0 to use the cluster size)", 
	         longDescription="The number of nodes, including itself, that must be close to a node for it to be in a "+
	                         "dense area.  Larger values are more conservative, and treat more of the nodes as noise.  "+
	                         "If this is 0, the minimum cluster size is used.",
	         exampleStringValue="0",
	         tooltip="Larger values treat more of the nodes as noise",
	         format="0", // Cytoscape shows 0 as 0E0 without this
	         groups={"HDBSCAN Parameters"}, gravity=2.0)
	public int minSamples = 0;

	@Tunable(description="Clusters to use", 
	         longDescription="HDBSCAN finds clusters within clusters. ```"+STABLE+"``` uses the ones that persist over "+
	                         "the largest range of densities, and ```"+LEAF+"``` uses the ones that don't contain any "+
	                         "others, which gives more clusters and usually more noise.",
	         exampleStringValue=STABLE,
	         groups={"HDBSCAN Parameters"}, gravity=3.0)
	public ListSingleSelection<String> selection = new ListSingleSelection<String>(STABLE, LEAF);

	@Tunable(description="Distance Metric", 
	         longDescription="The method to use to calculate the distance between nodes.",
	         exampleStringValue="Euclidean distance",
	         groups={"HDBSCAN Parameters"}, gravity=4.0)
	public ListSingleSelection<DistanceMetric> metric;

	@ContainsTunables
	public AttributeList attributeList = null;

	@Tunable(description="Use only selected nodes for cluster", 
	         longDescription="Only cluster the nodes that are selected.",
	         exampleStringValue="false",
	         groups={"HDBSCAN Parameters"}, gravity=100)
	public boolean selectedOnly = false;

	@Tunable(description="Create groups from clusters", 
	         longDescription="If this is set to true, Cytoscape groups will be created out of each cluster.",
	         exampleStringValue="false",
	         groups={"Visualization Options"}, gravity=150)
	public boolean createGroups = false;

	@Tunable(description="Show HeatMap when complete", 
	         longDescription="If this is set to true, a heatmap showing the resulting clusters will be shown.  "+
	                         "It doesn't include the nodes that are noise.",
	         exampleStringValue="false",
	         groups={"Visualization Options"}, gravity=151)
	public boolean showUI = false;

	public HDBSCANContext() {
		selection.setSelectedValue(STABLE);
		// The columns are always data, and not distances or correlations
		List<DistanceMetric> metrics = new ArrayList<>(DistanceMetric.getDistanceMetricList());
		metrics.remove(DistanceMetric.VALUE_IS_CORRELATION);
		metrics.remove(DistanceMetric.VALUE_IS_DISTANCE);
		metric = new ListSingleSelection<DistanceMetric>(metrics);
		metric.setSelectedValue(DistanceMetric.EUCLIDEAN);
	}

	public void setNetwork(CyNetwork network) {
		if (this.network != null && this.network.equals(network))
			return;

		this.network = network;
		if (attributeList == null)
			attributeList = new AttributeList(network, true);
		else
			attributeList.setNetwork(network);
	}

	public CyNetwork getNetwork() { return network; }

	public int getMinSamples() {
		return minSamples > 0 ? minSamples : minClusterSize;
	}

	public List<String> getParams() {
		List<String> params = new ArrayList<String>();
		params.add("minClusterSize="+minClusterSize);
		params.add("minSamples="+getMinSamples());
		params.add("selection="+selection.getSelectedValue());
		params.add("metric="+metric.getSelectedValue());
		params.add("nodeAttributeList="+attributeList.getNodeAttributeList());
		params.add("selectedOnly="+selectedOnly);
		params.add("createGroups="+createGroups);
		return params;
	}
}
