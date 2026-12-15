package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hdbscan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.stream.IntStream;

/**
 * Hierarchical density-based clustering.  This gives the same clusters as scikit-learn if there
 * aren't any tied distances.  Ties are common, because the distance between two points in a dense 
 * area is often the core distance of one of them.  scikit-learn splits tied points one at a time, so
 * the clusters can depend on the order of the points.  We split them all at once, as in the paper,
 * so the clusters only depend on the data.
 *
 * Distances are calculated as they're needed, so this only needs memory proportional to the
 * number of points.  The time is proportional to its square.
 *
 * See: Campello RJGB, Moulavi D, Sander J (2013). Density-Based Clustering Based on
 * Hierarchical Density Estimates. PAKDD 2013: 160-172.
 */
class RunHDBSCAN {
	static final int NOISE = -1;

	/** The distance between two points */
	interface Distance {
		double between(int point1, int point2);
	}

	private final int nPoints;
	private final Distance distance;
	private final int minClusterSize;
	private final int minSamples;
	private final boolean leafClusters;
	private final BooleanSupplier canceled;
	private final DoubleConsumer progress;

	// The condensed tree.  Cluster 0 is the root, and parents always come before their children.
	private final List<Cluster> tree = new ArrayList<>();
	// The cluster that each point was in just before it became noise, and the density at that time
	private final int[] lastCluster;
	private final double[] lastDensity;

	private int[] labels;
	private double[] probabilities;
	private int nClusters = 0;

	private static class Cluster {
		final int parent;
		final double birth;
		double stability = 0;
		// The density at which this cluster splits or the last of its points become noise
		double death = 0;
		boolean isLeaf = true;
		boolean selected = false;

		Cluster(int parent, double birth) {
			this.parent = parent;
			this.birth = birth;
		}
	}

	/**
	 * @param minClusterSize groups of points that are smaller than this are noise
	 * @param minSamples the number of points, including itself, that need to be near a point for it 
	 * to be in a dense area.  Larger values make more of the points noise.
	 * @param leafClusters use the smallest clusters in the tree rather than the most stable ones
	 */
	RunHDBSCAN(int nPoints, Distance distance, int minClusterSize, int minSamples, boolean leafClusters,
	           BooleanSupplier canceled, DoubleConsumer progress) {
		if (minClusterSize < 2)
			throw new IllegalArgumentException("The minimum cluster size must be at least 2");
		if (minSamples < 1 || minSamples > nPoints)
			throw new IllegalArgumentException("The minimum samples must be between 1 and the number of points");
		this.nPoints = nPoints;
		this.distance = distance;
		this.minClusterSize = minClusterSize;
		this.minSamples = minSamples;
		this.leafClusters = leafClusters;
		this.canceled = canceled;
		this.progress = progress;
		lastCluster = new int[nPoints];
		lastDensity = new double[nPoints];
	}

	/** @return false if it was canceled */
	boolean run() {
		double[] coreDistances = getCoreDistances();
		if (canceled.getAsBoolean()) return false;
		double[][] edges = getSpanningTree(coreDistances);
		if (canceled.getAsBoolean()) return false;
		condense(edges);
		selectClusters();
		labelPoints();
		return true;
	}

	/** The cluster of each point, numbered from 0 for the largest cluster, or NOISE */
	int[] getLabels() { return labels; }

	/** How strongly each point belongs to its cluster, from 0 (noise) to 1 */
	double[] getProbabilities() { return probabilities; }

	int getNClusters() { return nClusters; }

	// Missing distances are further away than anything else
	private double getDistance(int point1, int point2) {
		double d = distance.between(point1, point2);
		return Double.isNaN(d) ? Double.MAX_VALUE : d;
	}

	/** The distance from each point to its minSamples'th nearest neighbor, starting with itself */
	private double[] getCoreDistances() {
		double[] core = new double[nPoints];
		IntStream.range(0, nPoints).parallel().forEach(point -> {
			if (canceled.getAsBoolean()) return;
			double[] distances = new double[nPoints];
			for (int other = 0; other < nPoints; other++)
				distances[other] = other == point ? 0.0 : getDistance(point, other);
			Arrays.sort(distances);
			core[point] = distances[minSamples-1];
		});
		return core;
	}

	/**
	 * Use Prim's algorithm to find the minimum spanning tree of the mutual reachability
	 * distances, which are the distances between the points but at least their core distances.
	 *
	 * @return the two points and the distance for each edge, in order of increasing distance
	 */
	private double[][] getSpanningTree(double[] coreDistances) {
		double[][] edges = new double[Math.max(0, nPoints-1)][];
		// The points that aren't in the tree yet, the closest point that is, and its distance
		int[] remaining = IntStream.range(1, nPoints).toArray();
		int nRemaining = remaining.length;
		int[] closest = new int[nPoints];
		double[] closestDistance = new double[nPoints];
		Arrays.fill(closestDistance, Double.POSITIVE_INFINITY);

		int current = 0;
		for (int edge = 0; edge < edges.length; edge++) {
			if (canceled.getAsBoolean()) return null;
			if (edge % 100 == 0)
				progress.accept((double)edge/edges.length);

			final int added = current;
			IntStream.range(0, nRemaining).parallel().forEach(i -> {
				int point = remaining[i];
				double d = Math.max(getDistance(added, point), Math.max(coreDistances[added], coreDistances[point]));
				if (d < closestDistance[point]) {
					closestDistance[point] = d;
					closest[point] = added;
				}
			});

			int next = 0;
			for (int i = 1; i < nRemaining; i++)
				if (closestDistance[remaining[i]] < closestDistance[remaining[next]])
					next = i;
			current = remaining[next];
			edges[edge] = new double[] {closest[current], current, closestDistance[current]};
			// Keep the points in order, so that we're consistent about ties
			System.arraycopy(remaining, next+1, remaining, next, nRemaining-next-1);
			nRemaining--;
		}
		Arrays.sort(edges, (a, b) -> Double.compare(a[2], b[2]));
		return edges;
	}

	/**
	 * Build the single-linkage tree and then walk it from the root.  If at least two parts of a 
	 * split are large enough they become new clusters, otherwise the cluster has just lost some points.
	 */
	private void condense(double[][] edges) {
		// Points are numbered from 0, followed by the merges.  Everything that gets connected at
		// the same distance is a single merge.
		List<int[]> merges = new ArrayList<>();
		List<Double> distances = new ArrayList<>();
		int[] size = new int[nPoints+edges.length];
		Arrays.fill(size, 0, nPoints, 1);
		int[] parent = IntStream.range(0, size.length).toArray();
		for (int start = 0, end; start < edges.length; start = end) {
			double d = edges[start][2];
			for (end = start; end < edges.length && edges[end][2] == d; end++);

			// Find what is being connected, and then what each of them is connected to
			Set<Integer> connected = new TreeSet<>();
			for (int i = start; i < end; i++)
				for (int side = 0; side < 2; side++)
					connected.add(find(parent, (int)edges[i][side]));
			for (int i = start; i < end; i++)
				parent[find(parent, (int)edges[i][0])] = find(parent, (int)edges[i][1]);
			Map<Integer, List<Integer>> groups = new TreeMap<>();
			for (int node: connected)
				groups.computeIfAbsent(find(parent, node), root -> new ArrayList<>()).add(node);

			for (List<Integer> group: groups.values()) {
				int merge = nPoints+merges.size();
				for (int node: group) {
					size[merge] += size[node];
					parent[node] = merge;
				}
				merges.add(group.stream().mapToInt(Integer::intValue).toArray());
				distances.add(d);
			}
		}

		tree.add(new Cluster(-1, 0.0));
		// Pairs of a merge and the cluster it's in
		Deque<int[]> remaining = new ArrayDeque<>();
		if (!merges.isEmpty())
			remaining.add(new int[] {nPoints+merges.size()-1, 0});
		while (!remaining.isEmpty()) {
			int[] next = remaining.remove();
			int[] parts = merges.get(next[0]-nPoints);
			Cluster cluster = tree.get(next[1]);
			// This is infinite for identical points.  Those can only be in a cluster without any
			// others inside it, so it will always be selected.
			double density = 1.0/distances.get(next[0]-nPoints);
			cluster.death = density;

			boolean split = Arrays.stream(parts).filter(part -> size[part] >= minClusterSize).count() > 1;
			if (split) cluster.isLeaf = false;
			for (int part: parts) {
				if (size[part] < minClusterSize) {
					cluster.stability += (density-cluster.birth)*size[part];
					removePoints(part, merges, next[1], density);
				} else if (split) {
					cluster.stability += (density-cluster.birth)*size[part];
					tree.add(new Cluster(next[1], density));
					remaining.add(new int[] {part, tree.size()-1});
				} else {
					remaining.add(new int[] {part, next[1]});
				}
			}
		}
	}

	private void removePoints(int node, List<int[]> merges, int cluster, double density) {
		Deque<Integer> remaining = new ArrayDeque<>();
		remaining.push(node);
		while (!remaining.isEmpty()) {
			int next = remaining.pop();
			if (next < nPoints) {
				lastCluster[next] = cluster;
				lastDensity[next] = density;
			} else {
				for (int part: merges.get(next-nPoints))
					remaining.push(part);
			}
		}
	}

	private static int find(int[] parent, int node) {
		while (parent[node] != node) {
			parent[node] = parent[parent[node]];
			node = parent[node];
		}
		return node;
	}

	/**
	 * Select the clusters that are more stable than all of the clusters within them.  The root
	 * is never selected, because that would put everything in a single cluster.
	 */
	private void selectClusters() {
		double[] childStability = new double[tree.size()];
		for (int i = tree.size()-1; i > 0; i--) {
			Cluster cluster = tree.get(i);
			cluster.selected = cluster.isLeaf || (!leafClusters && cluster.stability >= childStability[i]);
			childStability[cluster.parent] += cluster.selected ? cluster.stability : childStability[i];
		}
		// Anything within a selected cluster is part of it
		boolean[] inside = new boolean[tree.size()];
		for (int i = 1; i < tree.size(); i++) {
			Cluster cluster = tree.get(i);
			inside[i] = inside[cluster.parent] || tree.get(cluster.parent).selected;
			if (inside[i]) cluster.selected = false;
		}
	}

	private void labelPoints() {
		// The selected cluster that each cluster is in
		int[] selected = new int[tree.size()];
		selected[0] = NOISE;
		for (int i = 1; i < selected.length; i++)
			selected[i] = tree.get(i).selected ? i : selected[tree.get(i).parent];

		// Number them by size, and then by their first point
		int[] size = new int[tree.size()];
		int[] first = new int[tree.size()];
		for (int point = nPoints-1; point >= 0; point--) {
			int cluster = selected[lastCluster[point]];
			if (cluster == NOISE) continue;
			size[cluster]++;
			first[cluster] = point;
		}
		int[] number = new int[tree.size()];
		int[] order = IntStream.range(1, tree.size()).filter(i -> tree.get(i).selected).boxed()
			.sorted((a, b) -> size[a] != size[b] ? Integer.compare(size[b], size[a]) : Integer.compare(first[a], first[b]))
			.mapToInt(Integer::intValue).toArray();
		nClusters = order.length;
		for (int i = 0; i < order.length; i++)
			number[order[i]] = i;

		labels = new int[nPoints];
		probabilities = new double[nPoints];
		for (int point = 0; point < nPoints; point++) {
			int cluster = selected[lastCluster[point]];
			if (cluster == NOISE) {
				labels[point] = NOISE;
			} else {
				labels[point] = number[cluster];
				double death = tree.get(cluster).death;
				probabilities[point] = lastDensity[point] >= death ? 1.0 : lastDensity[point]/death;
			}
		}
	}
}
