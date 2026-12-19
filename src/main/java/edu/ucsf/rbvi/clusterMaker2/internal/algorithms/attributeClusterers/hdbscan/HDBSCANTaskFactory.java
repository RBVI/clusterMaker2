package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hdbscan;

import java.util.Collections;
import java.util.List;

import org.cytoscape.work.TaskIterator;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.AbstractClusterTaskFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterTaskFactory.ClusterType;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterViz;

public class HDBSCANTaskFactory extends AbstractClusterTaskFactory {
	public HDBSCANTaskFactory(ClusterManager clusterManager) {
		super(clusterManager);
	}

	public String getShortName() {return HDBSCAN.SHORTNAME;}
	public String getName() {return HDBSCAN.NAME;}

	public ClusterViz getVisualizer() {
		return null;
	}

	public List<ClusterType> getTypeList() {
		return Collections.singletonList(ClusterType.ATTRIBUTE); 
	}

	public TaskIterator createTaskIterator() {
		// Don't share the settings, or the ones from one command would be used by the next
		return new TaskIterator(new HDBSCAN(new HDBSCANContext(), clusterManager));
	}

	@Override
	public String getLongDescription() {
		return "HDBSCAN (hierarchical density-based spatial clustering of applications with noise) "+
		       "finds groups of nodes that are packed more closely together than the nodes around "+
		       "them. It doesn't need to be told how many clusters there are, the clusters can have any shape "+
		       "and different densities, and nodes that aren't in a dense area are treated as noise rather than "+
		       "being forced into a cluster. The cluster number is saved in the ```"+HDBSCAN.CLUSTER_COLUMN+
		       "``` column and how strongly the node belongs to the cluster, from 0 to 1, in the ```"+
		       HDBSCAN.PROBABILITY_COLUMN+"``` column. Nodes that are noise don't have a value in either one. "+
		       "The columns should have similar ranges, because the ones with larger values have more influence "+
		       "on most of the distance metrics.";
	}

	@Override
	public String getExampleJSON() { 
		return HDBSCAN.getExampleJSON();
	}

	@Override
	public String getSupportsJSON() {
		return "true";
	}
}
