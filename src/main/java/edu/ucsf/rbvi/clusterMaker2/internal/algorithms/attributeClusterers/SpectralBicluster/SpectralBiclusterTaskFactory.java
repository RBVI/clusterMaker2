package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.SpectralBicluster;

import java.util.Collections;
import java.util.List;

import org.cytoscape.work.TaskIterator;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.AbstractClusterTaskFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterViz;

public class SpectralBiclusterTaskFactory extends AbstractClusterTaskFactory {
	SpectralBiclusterContext context = null;

	public SpectralBiclusterTaskFactory(ClusterManager clusterManager) {
		super(clusterManager);
		context = new SpectralBiclusterContext();
	}

	public String getShortName() {return SpectralBicluster.SHORTNAME;};
	public String getName() {return SpectralBicluster.NAME;};

	public ClusterViz getVisualizer() {
		return null;
	}

	public List<ClusterType> getTypeList() {
		return Collections.singletonList(ClusterType.ATTRIBUTE);
	}

	public TaskIterator createTaskIterator() {
		return new TaskIterator(new SpectralBicluster(context, clusterManager));
	}

	@Override
	public String getLongDescription() {
		return "Spectral biclustering (Kluger et al., 2003) finds a checkerboard structure in the data: "+
		       "the rows are divided into groups and the columns into groups, so that each row group "+
		       "and column group together form a bicluster with a similar level of values.  The data "+
		       "is normalized, and the rows and columns are clustered by k-means using the singular "+
		       "vectors that are closest to being piecewise constant.";
	}
}
