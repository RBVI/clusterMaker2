package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.edgeConverters;

import static org.junit.Assert.assertEquals;

import org.cytoscape.model.CyEdge;
import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.NetworkTestSupport;
import org.junit.Before;
import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;

/** Commands use the same settings for every run, and don't tell them when something changes */
public class EdgeAttributeHandlerTest {
	private CyNetwork network;
	private CyNode a, b, c;
	private CyEdge ab, bc;
	private EdgeAttributeHandler handler;

	@Before
	public void setUp() {
		network = new NetworkTestSupport().getNetwork();
		network.getDefaultEdgeTable().createColumn("large", Double.class, false);
		network.getDefaultEdgeTable().createColumn("small", Double.class, false);
		a = network.addNode();
		b = network.addNode();
		c = network.addNode();
		ab = addEdge(a, b, 10, 0.1);
		bc = addEdge(b, c, 20, 0.2);
		handler = new EdgeAttributeHandler(network);
		handler.adjustLoops = false;
		select("large");
	}

	private CyEdge addEdge(CyNode source, CyNode target, double large, double small) {
		CyEdge edge = network.addEdge(source, target, false);
		network.getRow(edge).set("large", large);
		network.getRow(edge).set("small", small);
		return edge;
	}

	private void select(String column) {
		handler.getattribute().setSelectedValue(column);
	}

	private void check(double expectedAB, double expectedBC) {
		CyMatrix matrix = handler.getMatrix();
		assertEquals(expectedAB, value(matrix, a, b), 1e-9);
		assertEquals(expectedBC, value(matrix, b, c), 1e-9);
	}

	private double value(CyMatrix matrix, CyNode source, CyNode target) {
		int row = matrix.getRowNodes().indexOf(source);
		int column = matrix.getRowNodes().indexOf(target);
		return matrix.hasValue(row, column) ? matrix.doubleValue(row, column) : 0;
	}

	@Test
	public void usesTheCurrentColumn() {
		check(10, 20);
		select("small");
		check(0.1, 0.2);
	}

	@Test
	public void usesTheCurrentWeights() {
		check(10, 20);
		network.getRow(ab).set("large", 15.0);
		check(15, 20);
	}

	@Test
	public void usesTheCurrentSelection() {
		handler.selectedOnly = true;
		network.getRow(a).set(CyNetwork.SELECTED, true);
		network.getRow(b).set(CyNetwork.SELECTED, true);
		assertEquals(2, handler.getMatrix().nRows());
		network.getRow(c).set(CyNetwork.SELECTED, true);
		assertEquals(3, handler.getMatrix().nRows());
	}

	// The dialog sets the cutoff to the smallest weight, which is larger than anything in the other column
	@Test
	public void automaticCutoffIsOnlyForItsColumn() {
		handler.getedgeCutOff();
		assertEquals(10, handler.edgeCutOff.getValue(), 1e-9);
		check(10, 20);
		select("small");
		check(0.1, 0.2);
	}

	@Test
	public void usesTheCutoff() {
		handler.getedgeCutOff();
		handler.edgeCutOff.setValue(15.0);
		handler.getedgeCutOff();
		check(0, 20);
	}
}
