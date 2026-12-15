package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.dimensionalityReduction.umapLocal;

import java.util.Collections;
import java.util.List;

import org.cytoscape.work.TaskIterator;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.AbstractClusterTaskFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterViz;

public class UMAPLocalTaskFactory extends AbstractClusterTaskFactory {
	private final UMAPLocalContext context = new UMAPLocalContext();

	public UMAPLocalTaskFactory(ClusterManager clusterManager) {
		super(clusterManager);
	}

	@Override
	public String getName() { return UMAPLocal.NAME; }

	@Override
	public String getShortName() { return UMAPLocal.SHORTNAME; }

	@Override
	public String getLongDescription() {
		return "Uniform Manifold Approximation and Projection (UMAP) is a dimension reduction technique that can be "+
		       "used for visualization, similarly to t-SNE.  It keeps nodes with similar data close together.  "+
		       "This version runs in Cytoscape and doesn't need a server."+
		       "<br/><br/>"+
		       "See McInnes, L, Healy, J, <i>UMAP: Uniform Manifold Approximation and Projection for Dimension "+
		       "Reduction</i>, ArXiv e-prints 1802.03426, 2018";
	}

	@Override
	public ClusterViz getVisualizer() { return null; }

	@Override
	public List<ClusterType> getTypeList() {
		return Collections.singletonList(ClusterType.DIMRED); 
	}

	@Override
	public TaskIterator createTaskIterator() {
		return new TaskIterator(new UMAPLocal(context, clusterManager));
	}
}
