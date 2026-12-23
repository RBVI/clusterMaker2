package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BiMine;

import java.util.ArrayList;
import java.util.List;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.work.ContainsTunables;
import org.cytoscape.work.Tunable;
import org.cytoscape.work.util.BoundedDouble;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.AttributeList;

public class BiMineContext {

	CyNetwork network;
		
	@Tunable(description="Threshold for Preprocessing", gravity=1)
	public BoundedDouble delta = new BoundedDouble(0.0, 1.0, Double.MAX_VALUE, true, true);
	
	@Tunable(description="Threshold for ASR", gravity=1)
	public Double alpha = 1.0;

	@Tunable(description="Minimum number of columns in a bicluster", gravity=2,
	         tooltip="<html>Rows are only combined if they share at least this many columns.<br/>"+
	                 "Over two columns any two rows are perfectly correlated (or anticorrelated),<br/>"+
	                 "so smaller values can produce a huge number of candidate biclusters.</html>")
	public int minColumns = 3;
	
	@ContainsTunables
	public AttributeList attributeList = null;

	public boolean selectedOnly = false;
	
	@Tunable(description="Use only selected nodes/edges for cluster", 
	         groups={"BiMine Parameters"}, gravity=100)
	public boolean getselectedOnly() { return selectedOnly; }
	
	public void setselectedOnly(boolean sel) {
		//if (network != null && this.selectedOnly != sel) kcluster.updateKEstimates(network, sel);
		this.selectedOnly = sel;
	}
		
	@Tunable(description="Create groups from clusters", groups={"Visualization Options"}, gravity=150)
	public boolean createGroups = false;

	@Tunable(description="Show HeatMap when complete", groups={"Visualization Options"}, gravity=151)
	public boolean showUI = false;


	public BiMineContext() {
	}

	public void setNetwork(CyNetwork network) {
		if (this.network != null && this.network.equals(network))
			return;

		this.network = network;
		if (attributeList == null)
			attributeList = new AttributeList(network);
		else
			attributeList.setNetwork(network);

		//kcluster.updateKEstimates(network, selectedOnly);
	}

	public CyNetwork getNetwork() { return network; }

	public List<String> getParams() {
		List<String> params = new ArrayList<String>();
		params.add("nodeAttributeList="+attributeList.getNodeAttributeList().toString());
		params.add("edgeAttribute="+attributeList.getEdgeAttribute());
		params.add("selectedOnly="+selectedOnly);
		params.add("createGroups="+createGroups);
		params.add("delta="+delta.getValue());
		params.add("alpha="+alpha);
		params.add("minColumns="+minColumns);
		params.add("bicluster=true");
		return params;
	}


}
