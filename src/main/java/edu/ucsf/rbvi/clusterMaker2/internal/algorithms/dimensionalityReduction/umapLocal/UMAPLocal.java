package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.dimensionalityReduction.umapLocal;

import java.awt.geom.Point2D;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.swing.SwingUtilities;

import org.cytoscape.command.StringToModel;
import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.work.ContainsTunables;
import org.cytoscape.work.ObservableTask;
import org.cytoscape.work.ProvidesTitle;
import org.cytoscape.work.TaskMonitor;
import org.cytoscape.work.Tunable;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.AbstractNetworkClusterer;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.ui.ScatterPlotDialog;
import edu.ucsf.rbvi.clusterMaker2.internal.utils.ModelUtils;

/**
 * UMAP that runs in Cytoscape, instead of on a server
 */
public class UMAPLocal extends AbstractNetworkClusterer implements ObservableTask {
	public static final String NAME = "UMAP";
	public static final String SHORTNAME = "umaplocal";

	@Tunable(description="Network to use", 
	         longDescription = StringToModel.CY_NETWORK_LONG_DESCRIPTION,
	         exampleStringValue = StringToModel.CY_NETWORK_EXAMPLE_STRING,
	         context="nogui")
	public CyNetwork network = null;

	@ContainsTunables
	public UMAPLocalContext context = null;

	private CyMatrix result = null;

	public UMAPLocal(UMAPLocalContext context, ClusterManager manager) {
		super(manager);
		this.context = context;
		if (network == null)
			network = clusterManager.getNetwork();
		context.setNetwork(network);
	}

	@Override
	public String getShortName() { return SHORTNAME; }

	@Override
	@ProvidesTitle
	public String getName() { return NAME; }

	@Override
	public void run(TaskMonitor monitor) {
		monitor.setTitle("Running UMAP");
		this.monitor = monitor;
		if (network == null)
			network = clusterManager.getNetwork();
		context.setNetwork(network);

		List<String> attributes = context.attributeList.getNodeAttributeList();
		if (attributes == null || attributes.isEmpty())
			throw new IllegalArgumentException("No node columns are selected");
		if (context.selectedOnly && 
		    network.getDefaultNodeTable().countMatchingRows(CyNetwork.SELECTED, true) == 0)
			throw new IllegalArgumentException("No nodes are selected");
		if (context.n_neighbors < 2 || context.n_epochs < 0 || !(context.min_dist >= 0.0 && context.min_dist <= 1.0))
			throw new IllegalArgumentException("There must be at least 2 neighbors, the minimum distance "+
			                    "must be from 0 to 1, and the number of epochs can't be negative");

		String[] columns = attributes.stream().map(attribute -> "node."+attribute).toArray(String[]::new);
		CyMatrix matrix = CyMatrixFactory.makeLargeMatrix(network, columns, context.selectedOnly, 
		                                                  context.ignoreMissing, false, false);
		if (matrix == null || matrix.nRows() < 3)
			throw new IllegalArgumentException("At least 3 nodes need to have values for all of the columns");

		double[][] data = new double[matrix.nRows()][matrix.nColumns()];
		for (int row = 0; row < data.length; row++)
			for (int column = 0; column < data[row].length; column++)
				data[row][column] = matrix.hasValue(row, column) ? matrix.doubleValue(row, column) : 0.0;
		if (context.scale) scaleColumns(data);

		double[][] layout = new RunUMAP(data, context.n_neighbors, context.min_dist, context.metric.getSelectedValue(),
		                                context.n_epochs, context.seed, () -> canceled, monitor::setProgress).run();
		if (layout == null) {
			monitor.setStatusMessage("Cancelled by user");
			return;
		}

		result = matrix.copy();
		result.initialize(layout.length, layout[0].length, layout);
		result.setColumnLabel(0, "X");
		result.setColumnLabel(1, "Y");
		if (context.showScatterPlot)
			SwingUtilities.invokeLater(() -> new ScatterPlotDialog(clusterManager, "UMAP", monitor, result));
	}

	static void scaleColumns(double[][] data) {
		for (int column = 0; column < data[0].length; column++) {
			double mean = 0.0;
			for (double[] row: data) mean += row[column] / data.length;
			double variance = 0.0;
			for (double[] row: data) variance += (row[column]-mean)*(row[column]-mean) / data.length;
			double deviation = Math.sqrt(variance);
			// If all of the values are the same, this can still be slightly more than 0
			if (deviation <= 1e-12*Math.abs(mean)) deviation = Double.POSITIVE_INFINITY;
			for (double[] row: data) row[column] = (row[column]-mean) / deviation;
		}
	}

	@Override
	public void cancel() {
		canceled = true;
	}

	@Override
	public List<Class<?>> getResultClasses() {
		return Arrays.asList(String.class, Map.class, CyMatrix.class);
	}

	@Override
	@SuppressWarnings("unchecked")
	public <R> R getResults(Class<? extends R> type) {
		if (result == null) 
			return type.equals(String.class) ? (R)"No results" : null;
		if (type.equals(String.class)) {
			for (int row = 0; row < result.nRows(); row++)
				result.setRowLabel(row, ModelUtils.getName(network, result.getRowNode(row)));
			return (R)result.printMatrix();
		} else if (type.equals(Map.class)) {
			Map<CyNode, Point2D> points = new HashMap<>();
			for (int row = 0; row < result.nRows(); row++)
				points.put(result.getRowNode(row), 
				           new Point2D.Double(result.doubleValue(row, 0), result.doubleValue(row, 1)));
			return (R)points;
		}
		return (R)result;
	}
}
