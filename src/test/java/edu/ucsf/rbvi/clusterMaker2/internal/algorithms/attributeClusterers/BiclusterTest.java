package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.*;

import org.cytoscape.model.*;
import org.cytoscape.work.TaskMonitor;
import org.junit.Test;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BicFinder.BicFinderContext;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BicFinder.RunBicFinder;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BiMine.BiMineContext;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.BiMine.RunBiMine;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.ChengChurch.ChengChurchContext;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.ChengChurch.RunChengChurch;
import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;

public class BiclusterTest {
	private final TaskMonitor monitor = mock(TaskMonitor.class);

	/** A network whose nodes n0, n1, ... have the values in columns c0, c1, ... (NaN = missing) */
	private static String[] network(CyNetwork network, double[][] values) {
		int m = values[0].length;
		String[] attrs = new String[m];
		for (int j = 0; j < m; j++) {
			network.getDefaultNodeTable().createColumn(String.format("c%02d", j), Double.class, false);
			attrs[j] = String.format("node.c%02d", j);
		}
		for (int i = 0; i < values.length; i++) {
			CyNode node = network.addNode();
			network.getRow(node).set(CyNetwork.NAME, String.format("n%03d", i));
			for (int j = 0; j < m; j++)
				if (!Double.isNaN(values[i][j]))
					network.getRow(node).set(String.format("c%02d", j), values[i][j]);
		}
		return attrs;
	}

	/** Random values with a few biclusters where rows rise and fall together */
	private static double[][] data(int n, int m, long seed, double missing) {
		Random random = new Random(seed);
		double[][] values = new double[n][m];
		for (double[] row: values)
			for (int j = 0; j < m; j++) row[j] = 1 + random.nextDouble()*4;
		for (int b = 0; b < 3; b++) {
			List<Integer> rows = new ArrayList<>(), cols = new ArrayList<>();
			for (int i = 0; i < n; i++) rows.add(i);
			for (int j = 0; j < m; j++) cols.add(j);
			Collections.shuffle(rows, random);
			Collections.shuffle(cols, random);
			double[] pattern = new double[m];
			for (int j = 0; j < m; j++) pattern[j] = random.nextDouble()*3;
			for (int i: rows.subList(0, n/5))
				for (int j: cols.subList(0, m/2))
					values[i][j] = 2 + pattern[j] + random.nextDouble()*0.3;
		}
		for (double[] row: values)
			for (int j = 0; j < m; j++) if (random.nextDouble() < missing) row[j] = Double.NaN;
		return values;
	}

	private static String describe(Map<Integer, List<Long>> nodes, Map<Integer, List<String>> attrs, CyNetwork network) {
		StringBuilder result = new StringBuilder();
		List<Integer> keys = new ArrayList<>(nodes.keySet());
		Collections.sort(keys);
		for (Integer key: keys) {
			result.append(key).append(":");
			for (Long suid: nodes.get(key)) result.append(" ").append(network.getRow(network.getNode(suid)).get(CyNetwork.NAME, String.class));
			result.append(" |");
			for (String attr: attrs.get(key)) result.append(" ").append(attr);
			result.append("\n");
		}
		return result.toString();
	}

	// --------------------------------------------------------------------------------------
	// Spearman's rho

	@Test
	public void spearmanMatchesKnownValues() {
		int[] all = {0, 1, 2, 3, 4};
		assertEquals(1.0, BiclusterUtils.spearman(new double[] {1, 2, 3, 4, 5}, new double[] {2, 4, 6, 8, 10}, all), 1e-12);
		assertEquals(-1.0, BiclusterUtils.spearman(new double[] {1, 2, 3, 4, 5}, new double[] {5, 4, 3, 2, 1}, all), 1e-12);
		// Ranks 0,1,2,3,4 and 1,0,3,2,4: sum of d^2 = 4, rho = 1 - 24/120
		assertEquals(0.8, BiclusterUtils.spearman(new double[] {1, 2, 3, 4, 5}, new double[] {2, 1, 4, 3, 5}, all), 1e-12);
		// Only the columns where both have values are used
		assertEquals(1.0, BiclusterUtils.spearman(new double[] {1, Double.NaN, 3, 4, 5}, new double[] {2, 1, 6, 8, 10}, all), 1e-12);
		assertEquals(0.0, BiclusterUtils.spearman(new double[] {1, Double.NaN}, new double[] {2, 3}, new int[] {0, 1}), 0.0);
		// Ties get the average rank
		assertEquals(2.5, BiclusterUtils.ranks(new double[] {5, 1, 5, 0}, 4)[0], 0.0);
	}

	// --------------------------------------------------------------------------------------
	// BicFinder, against a direct version of the original code

	private static String referenceBicFinder(double[][] d, double alpha, double delta, CyNetwork network, List<CyNode> nodes) {
		int n = d.length, m = d[0].length;
		int[][] disc = new int[n][m-1];
		for (int i = 0; i < n; i++)
			for (int j = 0; j < m-1; j++) {
				double c = Double.isNaN(d[i][j]) ? 0 : d[i][j], x = Double.isNaN(d[i][j+1]) ? 0 : d[i][j+1];
				disc[i][j] = c > x ? -1 : c < x ? 1 : 0;
			}
		int[] maxCSL = new int[n];
		int[][] count = new int[n][n];
		for (int i = 0; i < n; i++) {
			maxCSL[i] = -1;
			for (int j = i+1; j < n; j++) {
				for (int l = 0; l < m-1; l++) if (disc[i][l] == disc[j][l]) count[i][j]++;
				maxCSL[i] = Math.max(maxCSL[i], count[i][j]);
			}
		}
		List<List<Integer>> rowsFound = new ArrayList<>(), colsFound = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			final int fi = i;
			List<Integer> genes = new ArrayList<>(), conds = new ArrayList<>();
			for (int c = 0; c < m; c++) conds.add(c);
			List<Integer> ks = new ArrayList<>();
			for (int k = i+1; k < n; k++) ks.add(k);
			ks.sort((a, b) -> count[fi][b] - count[fi][a]); // stable: ties stay in row order
			for (int k: ks) {
				TreeSet<Integer> u = new TreeSet<>(genes); u.add(i); u.add(k);
				List<Integer> gc = new ArrayList<>(u);
				Set<Integer> common = new TreeSet<>();
				for (int l = 0; l < m-1; l++) if (disc[i][l] == disc[k][l]) { common.add(l); common.add(l+1); }
				List<Integer> cc = new ArrayList<>(conds); cc.retainAll(common);
				if (cc.isEmpty()) continue;
				double acsi = 1.0;
				if (gc.size() > 2) {
					long pairs = 0;
					int start = gc.indexOf(i);
					for (int a = start+1; a < gc.size(); a++)
						for (int b = a+1; b < gc.size(); b++)
							for (int l = 0; l < m-1; l++)
								if (disc[i][l] == disc[gc.get(a)][l] && disc[i][l] == disc[gc.get(b)][l]) pairs++;
					acsi = (double)pairs / maxCSL[i]; acsi *= 2; acsi /= ((double)(gc.size()-1)*(gc.size()-2));
				}
				if (acsi >= alpha) { genes = gc; conds = cc; }
			}
			if (genes.size() < 2) continue;
			boolean subset = false;
			for (int b = 0; b < rowsFound.size(); b++)
				if (rowsFound.get(b).containsAll(genes) && colsFound.get(b).containsAll(conds)) subset = true;
			if (subset) continue;
			if (referenceASR(d, genes, conds) >= delta) { rowsFound.add(genes); colsFound.add(conds); }
		}
		return describeLists(rowsFound, colsFound, 1);
	}

	/** Spearman from scratch: ranks by counting, over the columns where both rows have values */
	private static double referenceRho(double[] a, double[] b, List<Integer> cols) {
		List<Integer> use = new ArrayList<>();
		for (int c: cols) if (!Double.isNaN(a[c]) && !Double.isNaN(b[c])) use.add(c);
		int n = use.size();
		if (n < 2) return 0.0;
		double sum = 0;
		for (int c: use) {
			double ra = 0, rb = 0;
			for (int o: use) {
				ra += a[o] < a[c] ? 1 : a[o] == a[c] && o != c ? 0.5 : 0;
				rb += b[o] < b[c] ? 1 : b[o] == b[c] && o != c ? 0.5 : 0;
			}
			sum += (ra-rb)*(ra-rb);
		}
		return 1.0 - (6.0*sum/((double)n*((double)n*n-1.0)));
	}

	private static double referenceASR(double[][] d, List<Integer> genes, List<Integer> conds) {
		double sum = 0;
		for (int a = 0; a < genes.size(); a++)
			for (int b = a+1; b < genes.size(); b++)
				sum += referenceRho(d[genes.get(a)], d[genes.get(b)], conds);
		sum /= (double)genes.size()*(genes.size()-1);
		return 2*sum;
	}

	private static String describeLists(List<List<Integer>> rows, List<List<Integer>> cols, int first) {
		StringBuilder result = new StringBuilder();
		for (int b = 0; b < rows.size(); b++) {
			result.append(b+first).append(":");
			for (int r: rows.get(b)) result.append(String.format(" n%03d", r));
			result.append(" |");
			for (int c: cols.get(b)) result.append(String.format(" c%02d", c));
			result.append("\n");
		}
		return result.toString();
	}

	private String bicFinder(double[][] d, double alpha, double delta) {
		CyNetwork network = new NetworkTestSupport().getNetwork();
		String[] attrs = network(network, d);
		BicFinderContext context = new BicFinderContext();
		context.alpha.setValue(alpha);
		context.delta.setValue(delta);
		RunBicFinder run = new RunBicFinder(network, attrs, monitor, context);
		run.cluster(false);
		return describe(run.getClusterNodes(), run.getClusterAttrs(), network);
	}

	@Test
	public void bicFinderMatchesTheOriginalAlgorithm() {
		for (long seed = 1; seed <= 4; seed++) {
			double[][] d = data(40, 9, seed, seed % 2 == 0 ? 0.05 : 0.0);
			for (double alpha: new double[] {0.3, 0.5, 0.7}) {
				String expected = referenceBicFinder(d, alpha, 0.0, null, null);
				assertTrue(expected.length() > 0);
				assertEquals("seed "+seed+", alpha "+alpha, expected, bicFinder(d, alpha, 0.0));
			}
		}
	}

	// --------------------------------------------------------------------------------------
	// BiMine, against a direct version of the original code

	private static String referenceBiMine(double[][] d, double delta, double alpha, int minColumns) {
		int n = d.length, m = d[0].length;
		class Node { List<Integer> genes, conds; List<Node> children = new ArrayList<>(); Node parent;
			Node(List<Integer> g, List<Integer> c) { genes = g; conds = c; } }
		Node root = new Node(null, null);
		for (int i = 0; i < n; i++) {
			double sum = 0; int count = 0;
			for (double v: d[i]) if (!Double.isNaN(v)) { sum += v; count++; }
			double avg = count == 0 ? 0 : sum/count;
			List<Integer> conds = new ArrayList<>();
			for (int j = 0; j < m; j++)
				if (!Double.isNaN(d[i][j]) && avg != 0 && Math.abs(d[i][j]-avg)/Math.abs(avg) > delta) conds.add(j);
			Node child = new Node(new ArrayList<>(List.of(i)), conds);
			child.parent = root; root.children.add(child);
		}
		List<Node> level = root.children, leaves = new ArrayList<>();
		while (!level.isEmpty()) {
			List<Node> next = new ArrayList<>();
			for (Node node: level) {
				List<Node> sibs = node.parent.children;
				for (int j = sibs.indexOf(node)+1; j < sibs.size(); j++) {
					Node s = sibs.get(j);
					List<Integer> c = new ArrayList<>(node.conds); c.retainAll(s.conds);
					if (c.size() < minColumns) continue;
					List<Integer> g = new ArrayList<>(new TreeSet<>(node.genes) {{ addAll(s.genes); }});
					Collections.sort(c);
					if (referenceASR(d, g, c) >= alpha) { Node child = new Node(g, c); child.parent = node; node.children.add(child); }
				}
				if (node.children.isEmpty()) leaves.add(node); else next.addAll(node.children);
			}
			level = next;
		}
		Collections.reverse(leaves);
		List<List<Integer>> rows = new ArrayList<>(), cols = new ArrayList<>();
		for (Node leaf: leaves) {
			if (leaf.genes.size() < 2) continue;
			boolean subset = false;
			for (int b = 0; b < rows.size(); b++)
				if (rows.get(b).containsAll(leaf.genes) && cols.get(b).containsAll(leaf.conds)) subset = true;
			if (!subset) { rows.add(leaf.genes); cols.add(leaf.conds); }
		}
		return describeLists(rows, cols, 1);
	}

	private String biMine(double[][] d, double delta, double alpha, int minColumns) {
		CyNetwork network = new NetworkTestSupport().getNetwork();
		String[] attrs = network(network, d);
		BiMineContext context = new BiMineContext();
		context.delta.setValue(delta);
		context.alpha = alpha;
		context.minColumns = minColumns;
		RunBiMine run = new RunBiMine(network, attrs, monitor, context);
		run.cluster(false);
		return describe(run.getClusterNodes(), run.getClusterAttrs(), network);
	}

	@Test
	public void biMineMatchesTheOriginalAlgorithm() {
		for (long seed = 1; seed <= 4; seed++) {
			double[][] d = data(25, 8, seed, seed % 2 == 0 ? 0.05 : 0.0);
			for (double alpha: new double[] {0.6, 0.8}) {
				for (int minColumns: new int[] {1, 3}) {
					String expected = referenceBiMine(d, 0.2, alpha, minColumns);
					assertTrue(expected.length() > 0);
					assertEquals("seed "+seed+", alpha "+alpha+", minColumns "+minColumns,
					             expected, biMine(d, 0.2, alpha, minColumns));
				}
			}
		}
	}

	// --------------------------------------------------------------------------------------
	// Cheng & Church

	private RunChengChurch chengChurch(CyNetwork network, String[] attrs, int k, double delta) {
		ChengChurchContext context = new ChengChurchContext();
		context.nClusters = k;
		context.delta = delta;
		context.normalize = false;
		context.alpha.setValue(1.2);
		RunChengChurch run = new RunChengChurch(network, attrs, monitor, context);
		run.cluster(false);
		return run;
	}

	@Test
	public void chengChurchFindsAnAdditiveBicluster() {
		// Rows 5-14 and columns 2-7 follow row effect + column effect exactly; the rest is noise
		Random random = new Random(3);
		double[][] d = new double[40][10];
		for (double[] row: d) for (int j = 0; j < 10; j++) row[j] = random.nextDouble()*20;
		double[] colEffect = {0, 0, 1, 4, 2, 7, 3, 5, 0, 0};
		for (int i = 5; i < 15; i++) {
			double rowEffect = random.nextDouble()*3;
			for (int j = 2; j < 8; j++) d[i][j] = 10 + rowEffect + colEffect[j];
		}
		CyNetwork network = new NetworkTestSupport().getNetwork();
		String[] attrs = network(network, d);
		RunChengChurch run = chengChurch(network, attrs, 1, 0.01);
		assertEquals("0: n005 n006 n007 n008 n009 n010 n011 n012 n013 n014 | c02 c03 c04 c05 c06 c07\n",
		             describe(run.getClusterNodes(), run.getClusterAttrs(), network));
	}

	@Test
	public void chengChurchBiclustersHaveALowResidue() {
		for (long seed = 1; seed <= 3; seed++) {
			double[][] d = data(150, 12, seed, 0.03);
			CyNetwork network = new NetworkTestSupport().getNetwork();
			String[] attrs = network(network, d);
			RunChengChurch run = chengChurch(network, attrs, 3, 0.1);
			assertEquals(3, run.getClusterNodes().size());
			// Same input, same biclusters
			CyNetwork network2 = new NetworkTestSupport().getNetwork();
			String[] attrs2 = network(network2, d);
			assertEquals(describe(run.getClusterNodes(), run.getClusterAttrs(), network),
			             describe(chengChurch(network2, attrs2, 3, 0.1).getClusterNodes(),
			                      chengChurch(network2, attrs2, 3, 0.1).getClusterAttrs(), network2));
			// The first bicluster's residue, on the original values, is at most delta
			List<Integer> rows = run.getClusterRows().get(0), cols = run.getClusterCols().get(0);
			double[][] v = new double[rows.size()][cols.size()];
			boolean complete = true;
			for (int i = 0; i < rows.size(); i++)
				for (int j = 0; j < cols.size(); j++) { v[i][j] = d[rows.get(i)][cols.get(j)]; complete &= !Double.isNaN(v[i][j]); }
			if (complete) assertTrue(msr(v) <= 0.1);
		}
	}

	private static double msr(double[][] v) {
		int n = v.length, m = v[0].length;
		double[] rm = new double[n], cm = new double[m]; double all = 0;
		for (int i = 0; i < n; i++) for (int j = 0; j < m; j++) { rm[i] += v[i][j]/m; cm[j] += v[i][j]/n; all += v[i][j]/(n*m); }
		double s = 0;
		for (int i = 0; i < n; i++) for (int j = 0; j < m; j++) { double r = v[i][j]-rm[i]-cm[j]+all; s += r*r; }
		return s/(n*m);
	}

	@Test
	public void biMineStopsWhenThereAreTooManyCandidates() {
		long max = RunBiMine.MAX_NODES;
		try {
			RunBiMine.MAX_NODES = 50;
			CyNetwork network = new NetworkTestSupport().getNetwork();
			String[] attrs = network(network, data(40, 8, 1, 0.0));
			BiMineContext context = new BiMineContext();
			context.delta.setValue(0.1);
			context.alpha = 0.0;
			context.minColumns = 1;
			assertEquals(null, new RunBiMine(network, attrs, monitor, context).cluster(false));
		} finally {
			RunBiMine.MAX_NODES = max;
		}
	}

	@Test
	public void resultsListEachBiclustersNodesAndColumns() {
		CyNetwork network = new NetworkTestSupport().getNetwork();
		String[] attrs = network(network, data(40, 9, 2, 0.0));
		RunChengChurch run = chengChurch(network, attrs, 1, 0.1);
		String json = BiclusterUtils.<org.cytoscape.work.json.JSONResult>getResults(
		                 org.cytoscape.work.json.JSONResult.class, network, run.getClusterNodes(), run.getClusterAttrs()).getJSON();
		assertTrue(json, json.startsWith("{\"biclusters\":[{\"number\":0,\"nodes\":[{\"suid\":"));
		assertTrue(json, json.contains("\"name\":\"n0"));
		assertTrue(json, json.contains("\"columns\":[\"c0"));
		assertEquals("{\"biclusters\":[]}", BiclusterUtils.<org.cytoscape.work.json.JSONResult>getResults(
		                 org.cytoscape.work.json.JSONResult.class, network, null, null).getJSON());
		assertEquals("\"a\\\"b\"", BiclusterUtils.quote("a\"b"));
	}

	@Test
	public void biclusterMatrixIsReorderedAndDuplicatedWithEveryValue() {
		double[][] d = data(40, 9, 2, 0.0);
		CyNetwork network = new NetworkTestSupport().getNetwork();
		String[] attrs = network(network, d);
		RunChengChurch run = chengChurch(network, attrs, 2, 0.1);
		CyMatrix m = run.getBiclusterMatrix();
		int rows0 = run.getClusterRows().get(0).size(), cols0 = run.getClusterCols().get(0).size();
		assertEquals(rows0 + run.getClusterRows().get(1).size(), m.nRows());
		assertEquals(cols0 + run.getClusterCols().get(1).size(), m.nColumns());
		// Every cell has the row's value for that column, inside the blocks and out
		List<Integer> rows = new ArrayList<>(run.getClusterRows().get(0)); rows.addAll(run.getClusterRows().get(1));
		List<Integer> cols = new ArrayList<>(run.getClusterCols().get(0)); cols.addAll(run.getClusterCols().get(1));
		for (int i = 0; i < m.nRows(); i++)
			for (int j = 0; j < m.nColumns(); j++)
				assertEquals(d[rows.get(i)][cols.get(j)], m.doubleValue(i, j), 0.0);
		assertEquals(String.format("c%02d", cols.get(cols0)), m.getColumnLabel(cols0));
		assertEquals(0, run.getRowClustersArray()[0]);
		assertEquals(1, run.getColClustersArray()[cols0]);
	}
}
