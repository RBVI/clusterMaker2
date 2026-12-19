package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.cytoscape.model.CyNetwork;
import org.cytoscape.model.CyNode;
import org.cytoscape.model.NetworkTestSupport;
import org.cytoscape.work.TaskMonitor;
import org.cytoscape.work.json.JSONResult;
import org.cytoscape.work.util.ListSingleSelection;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hopach.HopachPAMClusterer;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hopach.HopachPAMContext;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.kmeans.KMeansCluster;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.kmeans.KMeansContext;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.kmedoid.KMedoidCluster;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.kmedoid.KMedoidContext;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.pam.PAMClusterer;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.pam.PAMContext;
import edu.ucsf.rbvi.clusterMaker2.internal.api.ClusterManager;
import edu.ucsf.rbvi.clusterMaker2.internal.api.DistanceMetric;

/** Check that the algorithms that share AbstractKClusterAlgorithm use their settings */
public class KClusterTest {
	// The even nodes go up and the odd ones go down.  The first half are small and the second half are large,
	// so the clusters are completely different for Euclidean distances and correlations.
	private static final int NODES = 40;

	// Choosing random centers used to never finish for two clusters and less than 32 nodes
	@Rule
	public Timeout timeout = Timeout.seconds(60);

	private CyNetwork network;
	private List<CyNode> nodes;
	private ClusterManager manager;
	private TaskMonitor monitor;

	@Before
	public void setUp() {
		network = new NetworkTestSupport().getNetwork();
		List<String> columns = Arrays.asList("a", "b", "c");
		for (String column: columns)
			network.getDefaultNodeTable().createColumn(column, Double.class, false);
		nodes = new ArrayList<>();
		for (int i = 0; i < NODES; i++) {
			CyNode node = network.addNode();
			nodes.add(node);
			network.getRow(node).set(CyNetwork.NAME, "n"+i);
			double direction = i % 2 == 0 ? 1 : -1;
			double size = i < NODES/2 ? 0 : 100;
			for (int j = 0; j < 3; j++)
				network.getRow(node).set(columns.get(j), size+direction*j+0.01*((i*7+j*3)%11));
		}
		manager = mock(ClusterManager.class);
		when(manager.getNetwork()).thenReturn(network);
		monitor = mock(TaskMonitor.class);
	}

	private <T extends AttributeList> void useColumns(T list) {
		list.nodeAttributeList.setSelectedValues(Arrays.asList("a", "b", "c"));
	}

	private KMeansContext kMeans(DistanceMetric metric) {
		KMeansContext context = new KMeansContext();
		context.setNetwork(network);
		useColumns(context.attributeList);
		context.metric.setSelectedValue(metric);
		context.kcluster.kNumber = 2;
		return context;
	}

	private KMedoidContext kMedoid(DistanceMetric metric) {
		KMedoidContext context = new KMedoidContext();
		context.setNetwork(network);
		useColumns(context.attributeList);
		context.metric.setSelectedValue(metric);
		context.kcluster.kNumber = 2;
		// It only starts once, so random centers occasionally give a different result
		context.kcluster.initializeNearCenter = true;
		return context;
	}

	private PAMContext pam(DistanceMetric metric) {
		PAMContext context = new PAMContext();
		context.setNetwork(network);
		useColumns(context.attributeList);
		context.metric.setSelectedValue(metric);
		context.kcluster.kNumber = 2;
		return context;
	}

	private HopachPAMContext hopach(DistanceMetric metric) {
		HopachPAMContext context = new HopachPAMContext();
		context.setNetwork(network);
		useColumns(context.attributeList);
		context.metric.setSelectedValue(metric);
		return context;
	}

	private Map<Integer, Integer> clusters() {
		Map<Integer, Integer> clusters = new TreeMap<>();
		for (String node: network.getRow(network).getList(ClusterManager.CLUSTER_NODE_ATTRIBUTE, String.class)) {
			String[] parts = node.split("\t");
			clusters.put(Integer.parseInt(parts[0].substring(1)), Integer.parseInt(parts[1]));
		}
		return clusters;
	}

	private void checkBySize() {
		Map<Integer, Integer> clusters = clusters();
		assertEquals(NODES, clusters.size());
		assertNotEquals(clusters.get(0), clusters.get(NODES-1));
		for (int i = 0; i < NODES; i++)
			assertEquals(clusters.get(i < NODES/2 ? 0 : NODES-1), clusters.get(i));
	}

	private void checkByDirection() {
		Map<Integer, Integer> clusters = clusters();
		assertEquals(NODES, clusters.size());
		assertNotEquals(clusters.get(0), clusters.get(1));
		for (int i = 0; i < NODES; i++)
			assertEquals(clusters.get(i % 2), clusters.get(i));
	}

	@Test
	public void kMeansUsesMetric() {
		new KMeansCluster(kMeans(DistanceMetric.EUCLIDEAN), manager).run(monitor);
		checkBySize();
		new KMeansCluster(kMeans(DistanceMetric.CORRELATION), manager).run(monitor);
		checkByDirection();
	}

	@Test
	public void kMedoidUsesMetric() {
		new KMedoidCluster(kMedoid(DistanceMetric.EUCLIDEAN), manager).run(monitor);
		checkBySize();
		new KMedoidCluster(kMedoid(DistanceMetric.CORRELATION), manager).run(monitor);
		checkByDirection();
	}

	@Test
	public void pamUsesMetric() {
		new PAMClusterer(pam(DistanceMetric.EUCLIDEAN), manager).run(monitor);
		checkBySize();
		new PAMClusterer(pam(DistanceMetric.CORRELATION), manager).run(monitor);
		checkByDirection();
	}

	@Test
	public void hopachUsesMetric() {
		new HopachPAMClusterer(hopach(DistanceMetric.EUCLIDEAN), manager).run(monitor);
		Map<Integer, Integer> euclidean = clusters();
		new HopachPAMClusterer(hopach(DistanceMetric.CORRELATION), manager).run(monitor);
		assertNotEquals(euclidean, clusters());
	}

	@Test
	public void usesOnlySelectedNodes() {
		for (int i = 0; i < NODES; i += 4)
			network.getRow(nodes.get(i)).set(CyNetwork.SELECTED, true);

		KMeansContext kMeans = kMeans(DistanceMetric.EUCLIDEAN);
		kMeans.selectedOnly = true;
		new KMeansCluster(kMeans, manager).run(monitor);
		checkSelected();

		KMedoidContext kMedoid = kMedoid(DistanceMetric.EUCLIDEAN);
		kMedoid.selectedOnly = true;
		new KMedoidCluster(kMedoid, manager).run(monitor);
		checkSelected();

		PAMContext pam = pam(DistanceMetric.EUCLIDEAN);
		pam.selectedOnly = true;
		new PAMClusterer(pam, manager).run(monitor);
		checkSelected();

		HopachPAMContext hopach = hopach(DistanceMetric.EUCLIDEAN);
		hopach.selectedOnly = true;
		new HopachPAMClusterer(hopach, manager).run(monitor);
		checkSelected();
	}

	private void checkSelected() {
		Map<Integer, Integer> clusters = clusters();
		assertEquals(NODES/4, clusters.size());
		for (int node: clusters.keySet())
			assertEquals(0, node % 4);
	}

	@Test
	public void moreClustersThanSelectedNodes() {
		for (int i = 0; i < 4; i++)
			network.getRow(nodes.get(i)).set(CyNetwork.SELECTED, true);
		KMeansContext context = kMeans(DistanceMetric.EUCLIDEAN);
		context.selectedOnly = true;
		context.kcluster.kNumber = 10;
		new KMeansCluster(context, manager).run(monitor);
		assertEquals(4, clusters().size());
	}

	@Test
	public void initializeNearCenter() {
		KMeansContext kMeans = kMeans(DistanceMetric.EUCLIDEAN);
		kMeans.kcluster.initializeNearCenter = true;
		new KMeansCluster(kMeans, manager).run(monitor);
		checkBySize();

		new KMedoidCluster(kMedoid(DistanceMetric.EUCLIDEAN), manager).run(monitor);
		checkBySize();
	}

	// This is how commands set the metric if they don't recognize the name
	@Test
	public void unknownMetric() throws Exception {
		KMeansContext context = kMeans(DistanceMetric.EUCLIDEAN);
		Field selected = ListSingleSelection.class.getDeclaredField("selected");
		selected.setAccessible(true);
		selected.set(context.metric, "Manhattan");
		checkRejected(new KMeansCluster(context, manager));
		assertNull(network.getDefaultNetworkTable().getColumn(ClusterManager.CLUSTER_NODE_ATTRIBUTE));

		// The settings are shared, so the next one has to work
		new KMeansCluster(context, manager).run(monitor);
		checkBySize();
	}

	@Test
	public void metricForEdgesNeedsEdges() {
		checkRejected(new KMedoidCluster(kMedoid(DistanceMetric.VALUE_IS_DISTANCE), manager));
	}

	private void checkRejected(AbstractAttributeClusterer task) {
		assertThrows(IllegalArgumentException.class, () -> task.run(monitor));
	}

	@Test
	public void resultsWithoutEnoughNodes() {
		KMeansContext context = kMeans(DistanceMetric.EUCLIDEAN);
		context.selectedOnly = true; // but there aren't any
		KMeansCluster task = new KMeansCluster(context, manager);
		task.run(monitor);
		verify(monitor).showMessage(eq(TaskMonitor.Level.ERROR), anyString());
		assertEquals("{}", task.getResults(JSONResult.class).getJSON());
		assertEquals("No clusters found", task.getResults(String.class));
	}

	// HOPACH uses these when it splits a small cluster into single nodes
	@Test
	public void singletonClusters() {
		Clusters clusters = new Clusters(3);
		assertArrayEquals(new int[] {1, 1, 1}, clusters.getSizes());
		assertArrayEquals(new int[] {0, 1, 2}, clusters.getClusterLabels());
	}

	@Test
	public void hopachHasResults() {
		HopachPAMClusterer task = new HopachPAMClusterer(hopach(DistanceMetric.EUCLIDEAN), manager);
		task.run(monitor);
		assertTrue(task.getResults(JSONResult.class).getJSON().contains("nodeCluster"));
	}
}
