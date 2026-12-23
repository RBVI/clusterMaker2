package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.MCL;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinPool;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.work.TaskMonitor;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.NodeCluster;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;

public class RunMCL {

	private final double inflationParameter; //density parameter 
	private final int number_iterations; //number of inflation/expansion cycles
	private final double clusteringThresh; //Threshold used to remove weak edges between distinct clusters
	private final double maxResidual; //The maximum residual to look for
	private final boolean forceDecliningResidual;
	private final int nThreads;
	private final CyMatrix distanceMatrix;
	private volatile boolean canceled = false;
	
	public RunMCL(CyMatrix dMat, double inflationParameter, int num_iterations, 
                double clusteringThresh, double maxResidual, int maxThreads, 
                boolean forceDecliningResidual, TaskMonitor monitor )
	{
		this.distanceMatrix = dMat;
		this.inflationParameter = inflationParameter;
		this.number_iterations = num_iterations;
		this.clusteringThresh = clusteringThresh;
		this.maxResidual = maxResidual;
		this.forceDecliningResidual = forceDecliningResidual;
		if (maxThreads > 0)
			nThreads = maxThreads;
		else
			nThreads = Math.max(1, Runtime.getRuntime().availableProcessors()-1);

		monitor.showMessage(TaskMonitor.Level.INFO,"InflationParameter = "+inflationParameter);
		monitor.showMessage(TaskMonitor.Level.INFO,"Iterations = "+num_iterations);
		monitor.showMessage(TaskMonitor.Level.INFO,"Clustering Threshold = "+clusteringThresh);
		monitor.showMessage(TaskMonitor.Level.INFO,"Threads = "+nThreads);
		monitor.showMessage(TaskMonitor.Level.INFO,"Matrix info: = "+distanceMatrix.printMatrixInfo());
	}
	
	public void cancel () { canceled = true; }

	/**
	 * Run the algorithm
	 *
	 * @return the clusters, largest first, or null if it was canceled or there aren't any.  Nodes
	 * that aren't connected to any other node aren't in a cluster.
	 */
	public List<NodeCluster> run(CyNetwork network, TaskMonitor monitor)
	{
		long startTime = System.currentTimeMillis();

		MCLMatrix matrix;
		// Parallel streams use the pool that they're started from, which lets us limit the threads
		ForkJoinPool pool = new ForkJoinPool(nThreads);
		try {
			matrix = pool.submit(() -> iterate(monitor)).get();
		} catch (InterruptedException e) {
			canceled = true;
			Thread.currentThread().interrupt();
			return null;
		} catch (ExecutionException e) {
			throw new RuntimeException("MCL failed: "+e.getCause().getMessage(), e.getCause());
		} finally {
			pool.shutdown();
		}

		if (canceled) {
			monitor.setStatusMessage("canceled");
			return null;
		}

		monitor.setStatusMessage("Assigning nodes to clusters");
		List<NodeCluster> clusters = getClusters(matrix.getComponents());
		monitor.setStatusMessage("Created "+clusters.size()+" clusters");
		monitor.setStatusMessage("Total runtime = "+(System.currentTimeMillis()-startTime)+"ms");

		return clusters.isEmpty() ? null : clusters;
	}

	private MCLMatrix iterate(TaskMonitor monitor) {
		MCLMatrix matrix = MCLMatrix.create(distanceMatrix);
		double residual = 1.0;
		for (int i = 0; i < number_iterations && residual > maxResidual && !canceled; i++) {
			long t = System.currentTimeMillis();
			monitor.setProgress((double)i/(double)number_iterations);
			monitor.setStatusMessage("Iteration: "+(i+1));

			matrix = matrix.iterate(inflationParameter, clusteringThresh, () -> canceled);
			if (canceled) break;

			double newResidual = matrix.getResidual();
			if (forceDecliningResidual && newResidual >= residual) break;
			residual = newResidual;

			monitor.showMessage(TaskMonitor.Level.INFO,"Iteration "+(i+1)+" took "
			                    +(System.currentTimeMillis()-t)+"ms.  Residual="+residual
			                    +", non-zero cells="+matrix.getNonZeroCount());
		}
		return matrix;
	}

	private List<NodeCluster> getClusters(int[] components) {
		Map<Integer, List<CyNode>> members = new TreeMap<>();
		for (int i = 0; i < components.length; i++)
			members.computeIfAbsent(components[i], k -> new ArrayList<>()).add(distanceMatrix.getRowNode(i));

		List<NodeCluster> clusters = new ArrayList<>();
		for (List<CyNode> nodes: members.values())
			if (nodes.size() > 1)
				clusters.add(new NodeCluster(nodes));

		clusters.sort((a, b) -> Integer.compare(b.size(), a.size()));
		for (int i = 0; i < clusters.size(); i++)
			clusters.get(i).setClusterNumber(i+1);
		return clusters;
	}
}
