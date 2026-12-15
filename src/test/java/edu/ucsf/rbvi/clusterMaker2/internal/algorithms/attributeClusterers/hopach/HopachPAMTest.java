package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hopach;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.Clusters;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hopach.types.SplitCost;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.pam.HopachablePAM;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.matrix.CyMatrixFactory;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.numeric.MeanSummarizer;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.numeric.MedianSummarizer;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.numeric.PrimitiveMeanSummarizer;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.numeric.PrimitiveMedianSummarizer;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.api.DistanceMetric;

/**
 * The last column of each data file is the cluster from an independent implementation (written in Python from the
 * description of the algorithm) with the same settings.
 */
public class HopachPAMTest {
	private CyMatrix matrix;
	private int[] expected;

	private void read(String name) throws IOException {
		try (BufferedReader in = new BufferedReader(new InputStreamReader(
				getClass().getResourceAsStream(name), StandardCharsets.UTF_8))) {
			List<String[]> rows = in.lines().map(line -> line.split(" ")).collect(Collectors.toList());
			int columns = rows.get(0).length-1;
			Double[] data = new Double[rows.size()*columns];
			expected = new int[rows.size()];
			for (int row = 0; row < rows.size(); row++) {
				for (int column = 0; column < columns; column++)
					data[row*columns+column] = Double.valueOf(rows.get(row)[column]);
				expected[row] = Integer.parseInt(rows.get(row)[columns]);
			}
			matrix = CyMatrixFactory.makeSmallMatrix(rows.size(), columns, data);
		}
	}

	private Clusters run(SplitCost cost, boolean median) {
		HopachablePAM partitioner = new HopachablePAM(null, matrix, DistanceMetric.EUCLIDEAN);
		partitioner.setParameters(5, 5, cost, median ? new MedianSummarizer() : new MeanSummarizer());
		HopachPAM hopach = new HopachPAM(partitioner);
		hopach.setParameters(4, 0, false, median ? new PrimitiveMedianSummarizer() : new PrimitiveMeanSummarizer());
		return hopach.run();
	}

	// The clusters can be in any order
	private void check(String name) throws IOException {
		read(name);
		Clusters clusters = run(SplitCost.AVERAGE_SPLIT_SILHOUETTE, false);
		Map<Integer, Integer> actual = new HashMap<>();
		for (int i = 0; i < expected.length; i++) {
			Integer previous = actual.putIfAbsent(expected[i], clusters.getClusterIndex(i));
			if (previous != null)
				assertEquals("row "+i, previous.intValue(), clusters.getClusterIndex(i));
		}
		assertEquals(actual.size(), clusters.getNumberOfClusters());
	}

	@Test
	public void threeGroups() throws IOException {
		check("three.txt");
	}

	@Test
	public void groupsWithDifferentSizes() throws IOException {
		check("uneven.txt");
	}

	@Test
	public void severalLevels() throws IOException {
		check("mixed.txt");
	}

	// Some of the clusters are too small to have a silhouette
	@Test
	public void otherSettings() throws IOException {
		read("uneven.txt");
		for (SplitCost cost: SplitCost.values()) {
			for (boolean median: new boolean[] {false, true}) {
				Clusters clusters = run(cost, median);
				assertEquals(expected.length, clusters.size());
				assertTrue(cost+" "+clusters.getCost(), clusters.getCost() < 1);
			}
		}
	}
}
