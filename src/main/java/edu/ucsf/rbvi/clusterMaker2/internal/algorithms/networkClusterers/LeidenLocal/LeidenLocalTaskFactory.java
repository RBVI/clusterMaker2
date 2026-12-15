package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.LeidenLocal;

import java.util.Collections;
import java.util.List;

import org.cytoscape.work.TaskIterator;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.AbstractClusterTaskFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterViz;

public class LeidenLocalTaskFactory extends AbstractClusterTaskFactory {
	private final LeidenLocalContext context = new LeidenLocalContext();

	public LeidenLocalTaskFactory(ClusterManager clusterManager) {
		super(clusterManager);
	}

	@Override
	public String getName() { return LeidenLocalCluster.NAME; }

	@Override
	public String getShortName() { return LeidenLocalCluster.SHORTNAME; }

	@Override
	public String getLongDescription() {
		return "The Leiden algorithm finds communities in a network.  It is similar to the Louvain algorithm, "+
		       "but it is faster, finds better communities, and guarantees that they are connected.  "+
		       "This version runs in Cytoscape and doesn't need a server."+
		       "<br/><br/>"+
		       "See Traag, V. A., Waltman, L., & van Eck, N. J. (2019). From Louvain to Leiden: guaranteeing "+
		       "well-connected communities. Scientific reports, 9(1), 5233. "+
		       "http://dx.doi.org/10.1038/s41598-019-41695-z";
	}

	@Override
	public ClusterViz getVisualizer() { return null; }

	@Override
	public List<ClusterType> getTypeList() {
		return Collections.singletonList(ClusterType.NETWORK);
	}

	@Override
	public TaskIterator createTaskIterator() {
		return new TaskIterator(new LeidenLocalCluster(context, clusterManager));
	}
}
