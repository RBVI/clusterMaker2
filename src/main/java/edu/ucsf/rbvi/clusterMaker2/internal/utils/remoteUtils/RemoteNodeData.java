package edu.ucsf.rbvi.clusterMaker2.internal.utils.remoteUtils;

import java.util.ArrayList;
import java.util.List;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.CyRow;
import org.cytoscape.model.CyTable;
import org.cytoscape.work.TaskMonitor;

/**
 * Collects the node data that we send to the remote dimensionality reduction services.
 */
public class RemoteNodeData {

	/**
	 * Get one row of values for each node.  Nodes that are missing any of the values are left
	 * out, since there is no number we could send that wouldn't change the result.
	 *
	 * @param network the network with the nodes
	 * @param columns the node columns to get, starting with the name column
	 * @param selectedOnly if true, only use selected nodes
	 * @param resultPrefix the prefix of the "_x" and "_y" result columns. If these exist from a
	 * previous run, they are cleared for the nodes we leave out.
	 * @param monitor used to report the number of nodes that were left out
	 * @return the rows, with the values in the same order as columns
	 */
	public static List<List<String>> getRows(CyNetwork network, List<String> columns, boolean selectedOnly,
	                                         String resultPrefix, TaskMonitor monitor) {
		CyTable nodeTable = network.getDefaultNodeTable();
		List<List<String>> data = new ArrayList<>();
		int skipped = 0;
		for (CyNode node: network.getNodeList()) {
			CyRow row = network.getRow(node);
			if (selectedOnly && !Boolean.TRUE.equals(row.get(CyNetwork.SELECTED, Boolean.class)))
				continue;

			List<String> values = getValues(nodeTable, row, columns);
			if (values != null) {
				data.add(values);
				continue;
			}

			skipped++;
			for (String suffix: new String[] {"_x", "_y"}) {
				if (nodeTable.getColumn(resultPrefix+suffix) != null)
					row.set(resultPrefix+suffix, null);
			}
		}

		if (skipped > 0)
			monitor.showMessage(TaskMonitor.Level.WARN,
			                    "Left out "+skipped+" nodes with missing values in the selected columns");
		return data;
	}

	// Returns null if any of the values are missing
	private static List<String> getValues(CyTable nodeTable, CyRow row, List<String> columns) {
		List<String> values = new ArrayList<>();
		for (String columnName: columns) {
			Object value = row.get(columnName, nodeTable.getColumn(columnName).getType());
			if (value == null || (value instanceof Double && ((Double)value).isNaN()))
				return null;
			values.add(value.toString());
		}
		return values;
	}
}
