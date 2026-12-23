package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.SpectralBicluster;

import java.util.ArrayList;
import java.util.List;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.work.ContainsTunables;
import org.cytoscape.work.Tunable;
import org.cytoscape.work.util.ListSingleSelection;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.AttributeList;

public class SpectralBiclusterContext {
	CyNetwork network;

	@Tunable(description="Number of row clusters", gravity=1.0,
	         tooltip="<html>The number of groups to divide the rows (nodes) into</html>")
	public int nRowClusters = 3;

	@Tunable(description="Number of column clusters", gravity=2.0,
	         tooltip="<html>The number of groups to divide the columns into.  Each row cluster and<br/>"+
	                 "column cluster together form a bicluster, so there are rows &times; columns biclusters.</html>")
	public int nColClusters = 3;

	@Tunable(description="Normalization", gravity=3.0,
	         tooltip="<html><b>bistochastic</b>: scale rows and columns until each has the same sum (recommended)<br/>"+
	                 "<b>scale</b>: scale rows and columns once<br/>"+
	                 "<b>log</b>: take the log, then remove the row, column and overall means<br/>"+
	                 "The data is shifted first so that its smallest value is 0 (1 for log).</html>")
	public ListSingleSelection<String> method =
		new ListSingleSelection<String>(RunSpectralBicluster.BISTOCHASTIC, RunSpectralBicluster.SCALE,
		                                RunSpectralBicluster.LOG);

	@Tunable(description="Number of singular vectors to compute", groups={"Advanced"}, gravity=10.0,
	         params="displayState=collapsed")
	public int nComponents = 6;

	@Tunable(description="Number of singular vectors to cluster with", groups={"Advanced"}, gravity=11.0,
	         tooltip="<html>Of the singular vectors computed, how many of those closest to being<br/>"+
	                 "piecewise constant are used to cluster the rows and columns</html>")
	public int nBest = 3;

	@ContainsTunables
	public AttributeList attributeList = null;

	public boolean selectedOnly = false;
	@Tunable(description="Use only selected nodes/edges for cluster",
	         groups={"Spectral Bicluster Parameters"}, gravity=100)
	public boolean getselectedOnly() { return selectedOnly; }
	public void setselectedOnly(boolean sel) {
		this.selectedOnly = sel;
	}

	@Tunable(description="Create groups from clusters", groups={"Visualization Options"}, gravity=150)
	public boolean createGroups = false;

	@Tunable(description="Show HeatMap when complete", groups={"Visualization Options"}, gravity=151)
	public boolean showUI = false;

	public SpectralBiclusterContext() {
	}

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

	public List<String> getParams() {
		List<String> params = new ArrayList<String>();
		params.add("nodeAttributeList="+attributeList.getNodeAttributeList().toString());
		params.add("edgeAttribute="+attributeList.getEdgeAttribute());
		params.add("selectedOnly="+selectedOnly);
		params.add("createGroups="+createGroups);
		params.add("nRowClusters="+nRowClusters);
		params.add("nColClusters="+nColClusters);
		params.add("method="+method.getSelectedValue());
		params.add("nComponents="+nComponents);
		params.add("nBest="+nBest);
		params.add("bicluster=true");
		return params;
	}
}
