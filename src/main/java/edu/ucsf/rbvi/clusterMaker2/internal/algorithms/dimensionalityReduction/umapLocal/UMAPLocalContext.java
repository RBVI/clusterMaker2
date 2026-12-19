package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.dimensionalityReduction.umapLocal;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.work.ContainsTunables;
import org.cytoscape.work.Tunable;
import org.cytoscape.work.util.ListSingleSelection;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.AttributeList;

public class UMAPLocalContext {
	private CyNetwork network;

	@ContainsTunables
	public AttributeList attributeList = null;

	@Tunable(description="Use only selected nodes",
	         longDescription="If this is set to ```true```, only the selected nodes will be included in the result",
	         exampleStringValue="false",
	         groups={"UMAP Parameters"}, gravity=65)
	public boolean selectedOnly = false;

	@Tunable(description="Ignore nodes with missing data", 
	         longDescription="Ignore any nodes that have missing data.  If this is not selected, "+
	                         "missing values will be set to 0.",
	         exampleStringValue="true",
	         groups={"UMAP Parameters"}, gravity=66)
	public boolean ignoreMissing = true;

	@Tunable(description="Number of neighbors",
	         longDescription="How many nodes to use as the neighborhood of each node, including the node itself.  "+
	                         "Lower values show more of the local structure of the data, and higher values show more of "+
	                         "the overall structure.",
	         exampleStringValue="15",
	         tooltip="<html>Lower values show more of the local structure of the data,<br/>"+
	                 "and higher values show more of the overall structure.</html>",
	         groups={"UMAP Parameters"}, gravity=67)
	public int n_neighbors = 15;

	@Tunable(description="Minimum distance",
	         longDescription="How close together nodes can be in the result, from 0 to 1.  Lower values make tighter clusters.",
	         exampleStringValue="0.1",
	         tooltip="Lower values make tighter clusters",
	         groups={"UMAP Parameters"}, gravity=68)
	public double min_dist = 0.1;

	@Tunable(description="Metric",
	         longDescription="How to calculate the distances between the nodes in the original data",
	         exampleStringValue="euclidean",
	         groups={"UMAP Parameters"}, gravity=69)
	public ListSingleSelection<RunUMAP.Metric> metric = new ListSingleSelection<>(RunUMAP.Metric.values());

	@Tunable(description="Scale the columns",
	         longDescription="If this is set to ```true```, change each column to have a mean of 0 and a standard "+
	                         "deviation of 1 first, so that they are all equally important",
	         exampleStringValue="true",
	         groups={"UMAP Parameters"}, gravity=70)
	public boolean scale = true;

	@Tunable(description="Number of epochs (0 to choose automatically)",
	         longDescription="How long to spend improving the result.  If this is 0, use 500 for up to 10,000 nodes, "+
	                         "and 200 for more than that.",
	         exampleStringValue="0",
	         groups={"UMAP Parameters"}, gravity=71)
	public int n_epochs = 0;

	@Tunable(description="Random seed",
	         longDescription="The same seed always gives the same result for the same data",
	         exampleStringValue="1",
	         groups={"UMAP Parameters"}, gravity=72)
	public int seed = 1;

	@Tunable(description="Show scatter plot with results",
	         longDescription="If this is set to ```true```, show the scatter plot after the calculation is complete",
	         exampleStringValue="true",
	         groups={"Result Options"}, gravity=73)
	public boolean showScatterPlot = true;

	public void setNetwork(CyNetwork network) {
		if (this.network != null && this.network.equals(network))
			return;
		this.network = network;
		if (attributeList == null)
			attributeList = new AttributeList(network);
		else
			attributeList.setNetwork(network);
	}

	public CyNetwork getNetwork() { return network; }
}
