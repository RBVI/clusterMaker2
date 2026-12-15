package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.LeidenLocal;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.work.ContainsTunables;
import org.cytoscape.work.Tunable;
import org.cytoscape.work.swing.TunableUIHelper;
import org.cytoscape.work.util.ListSingleSelection;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.AdvancedProperties;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.NetworkVizProperties;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterAlgorithmContext;
import edu.ucsf.rbvi.clusterMaker2.internal.utils.ModelUtils;

public class LeidenLocalContext implements ClusterAlgorithmContext {
	static final String MODULARITY = "modularity";
	static final String CPM = "CPM";

	CyNetwork network;

	private ListSingleSelection<String> attribute;
	@Tunable(description = "Edge weights", groups={"Source for array data"}, params="displayState=uncollapsed", 
	         longDescription = "The edge column containing the weights to be used for the clustering.  Higher weights "+
	                           "must mean that the nodes are more similar.  Edges without a weight, or with a weight "+
	                           "that isn't positive, aren't used.  "+
	                           "If no weight column is used, select ```--None--```",
	         exampleStringValue = "weight",
	         gravity=1.0)
	public ListSingleSelection<String> getattribute() {
		attribute = ModelUtils.updateEdgeAttributeList(network, attribute);
		return attribute;
	}
	public void setattribute(ListSingleSelection<String> attr) { }

	@Tunable(description = "Cluster only selected nodes", 
	         longDescription = "Only use the selected nodes, and the edges between them",
	         exampleStringValue = "false",
	         groups={"Source for array data"}, gravity=2.0)
	public boolean selectedOnly = false;

	@Tunable(description = "Objective function",
	         longDescription = "Whether to optimize modularity or the Constant Potts Model (CPM).  With CPM, the resolution "+
	                           "parameter is the density that communities need to have, so it usually needs to be much "+
	                           "less than 1.",
	         exampleStringValue = MODULARITY,
	         tooltip = "<html>With CPM, the resolution parameter is the density that communities<br/>"+
	                   "need to have, so it usually needs to be much less than 1.</html>",
	         groups = {"Leiden Settings"}, gravity = 3.0)
	public ListSingleSelection<String> objective_function = new ListSingleSelection<>(MODULARITY, CPM);

	@Tunable(description = "Resolution parameter",
	         longDescription = "Higher resolutions find more, smaller communities, and "+
	                           "lower resolutions find fewer, larger communities.",
	         exampleStringValue = "1.0",
	         tooltip = "<html>Higher resolutions find more, smaller communities, and<br/>"+
	                   "lower resolutions find fewer, larger communities.</html>",
	         groups = {"Leiden Settings"}, gravity = 4.0)
	public double resolution_parameter = 1.0;

	@Tunable(description = "Beta value",
	         longDescription = "How random the refinement step of the algorithm is",
	         exampleStringValue = "0.01",
	         groups = {"Leiden Settings"}, gravity = 5.0)
	public double beta = 0.01;

	@Tunable(description = "Maximum number of iterations",
	         longDescription = "Each iteration may improve the communities further.  It stops sooner if nothing changes.",
	         exampleStringValue = "10",
	         groups = {"Leiden Settings"}, gravity = 6.0)
	public int n_iterations = 10;

	@Tunable(description = "Random seed",
	         longDescription = "The same seed always gives the same communities for the same network",
	         exampleStringValue = "1",
	         groups = {"Leiden Settings"}, gravity = 7.0)
	public int seed = 1;

	@ContainsTunables
	public AdvancedProperties advancedAttributes = new AdvancedProperties("__leidenLocalCluster", false);

	@ContainsTunables
	public NetworkVizProperties vizProperties = new NetworkVizProperties();

	public void setNetwork(CyNetwork network) {
		this.network = network;
	}

	public CyNetwork getNetwork() { return network; }

	public String getClusterAttribute() { return advancedAttributes.clusterAttribute; }

	public void setUIHelper(TunableUIHelper helper) { }
}
