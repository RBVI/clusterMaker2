package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.networkClusterers.LeidenLocal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.BooleanSupplier;

/**
 * The Leiden algorithm for finding communities.
 *
 * See: Traag VA, Waltman L, van Eck NJ (2019). From Louvain to Leiden: guaranteeing well-connected
 * communities. Scientific Reports 9, 5233.
 *
 * This doesn't depend on Cytoscape.
 */
public class RunLeiden {
	/** An undirected network with weights for the nodes and the edges */
	static class Graph {
		final int n;
		// The neighbors of node i are from offsets[i] to offsets[i+1].  This doesn't include loops.
		final int[] offsets;
		final int[] neighbors;
		final double[] weights;
		final double[] nodeWeights;

		Graph(int n, int[] sources, int[] targets, double[] edgeWeights, int edges, double[] nodeWeights) {
			this.n = n;
			this.nodeWeights = nodeWeights;
			offsets = new int[n+1];
			for (int i = 0; i < edges; i++) {
				if (sources[i] == targets[i]) continue;
				offsets[sources[i]+1]++;
				offsets[targets[i]+1]++;
			}
			for (int i = 0; i < n; i++)
				offsets[i+1] += offsets[i];
			neighbors = new int[offsets[n]];
			weights = new double[offsets[n]];
			int[] next = Arrays.copyOf(offsets, n);
			for (int i = 0; i < edges; i++) {
				if (sources[i] == targets[i]) continue;
				weights[next[sources[i]]] = edgeWeights[i];
				neighbors[next[sources[i]]++] = targets[i];
				weights[next[targets[i]]] = edgeWeights[i];
				neighbors[next[targets[i]]++] = sources[i];
			}
		}
	}

	private final Graph graph;
	private final double resolution;
	private final double beta;
	private final Random random;
	private final BooleanSupplier cancelled;

	// For modularity
	private final double[] strengths;
	private final double totalStrength;
	private final int[] sources;
	private final int[] targets;
	private final double[] edgeWeights;

	private int iterations = 0;

	/**
	 * @param n the number of nodes
	 * @param sources one end of each edge, from 0 to n-1
	 * @param targets the other end of each edge
	 * @param edgeWeights must all be more than 0
	 * @param modularity true to optimize modularity, and false for the Constant Potts Model (CPM)
	 * @param resolution higher values find more communities
	 * @param beta how random the refinement step is
	 * @param cancelled checked regularly
	 */
	public RunLeiden(int n, int[] sources, int[] targets, double[] edgeWeights, boolean modularity,
	                 double resolution, double beta, long seed, BooleanSupplier cancelled) {
		this.sources = sources;
		this.targets = targets;
		this.edgeWeights = edgeWeights;
		this.beta = beta;
		this.cancelled = cancelled;
		random = new Random(seed);

		strengths = new double[n];
		double total = 0.0;
		for (int i = 0; i < sources.length; i++) {
			strengths[sources[i]] += edgeWeights[i];
			strengths[targets[i]] += edgeWeights[i];
			total += 2*edgeWeights[i];
		}
		totalStrength = total;

		double[] nodeWeights = strengths;
		if (modularity) {
			this.resolution = total > 0.0 ? resolution / total : 0.0;
		} else {
			this.resolution = resolution;
			nodeWeights = new double[n];
			Arrays.fill(nodeWeights, 1.0);
		}
		graph = new Graph(n, sources, targets, edgeWeights, sources.length, nodeWeights);
	}

	/**
	 * @param maxIterations stop after this many, or when nothing changes
	 * @return the community of each node, starting from 0 for the largest one, or null if it was cancelled
	 */
	public int[] run(int maxIterations) {
		int[] membership = singletons(graph.n);
		for (iterations = 0; iterations < maxIterations; ) {
			int[] next = iterate(membership);
			if (next == null) return null;
			iterations++;
			boolean same = Arrays.equals(renumber(next), renumber(membership));
			membership = next;
			if (same) break;
		}
		return sortBySize(membership);
	}

	/** The number of iterations that were used */
	public int getIterations() { return iterations; }

	/** Get the modularity of any set of communities (with a resolution of 1) */
	public double getModularity(int[] membership) {
		if (totalStrength == 0.0) return 0.0;
		double[] communities = new double[graph.n];
		for (int i = 0; i < graph.n; i++)
			communities[membership[i]] += strengths[i];
		double result = 0.0;
		for (int i = 0; i < sources.length; i++)
			if (membership[sources[i]] == membership[targets[i]])
				result += 2*edgeWeights[i] / totalStrength;
		for (double strength: communities)
			result -= (strength/totalStrength) * (strength/totalStrength);
		return result;
	}

	private int[] iterate(int[] start) {
		Graph g = graph;
		// The node in g for each of the original nodes
		int[] nodes = singletons(graph.n);
		int[] membership = renumber(start);
		while (true) {
			if (!moveNodes(g, membership)) return null;
			membership = renumber(membership);
			int communities = count(membership);
			if (communities == g.n) break;

			int[] refined = refine(g, membership, communities);
			if (refined == null) return null;
			int refinedCount = count(refined);
			if (refinedCount == g.n) {
				// The refinement didn't merge anything, so use the communities
				refined = membership;
				refinedCount = communities;
			}

			int[] nextMembership = new int[refinedCount];
			for (int i = 0; i < g.n; i++)
				nextMembership[refined[i]] = membership[i];
			for (int i = 0; i < nodes.length; i++)
				nodes[i] = refined[nodes[i]];
			g = aggregate(g, refined, refinedCount);
			membership = nextMembership;
		}
		int[] result = new int[nodes.length];
		for (int i = 0; i < nodes.length; i++)
			result[i] = membership[nodes[i]];
		return result;
	}

	/**
	 * Move each node to the best community, until there aren't any more improvements.
	 * This only visits nodes again if one of their neighbors moved.
	 *
	 * @return false if it was cancelled
	 */
	private boolean moveNodes(Graph g, int[] membership) {
		double[] totals = new double[g.n];
		int[] sizes = new int[g.n];
		for (int i = 0; i < g.n; i++) {
			totals[membership[i]] += g.nodeWeights[i];
			sizes[membership[i]]++;
		}
		int[] empty = new int[g.n];
		int emptyCount = 0;
		for (int i = g.n-1; i >= 0; i--)
			if (sizes[i] == 0) empty[emptyCount++] = i;

		// All of the nodes that need to be visited, as a circular queue
		int[] queue = shuffled(g.n);
		boolean[] queued = new boolean[g.n];
		Arrays.fill(queued, true);
		int head = 0;
		int length = g.n;

		double[] links = new double[g.n];
		int[] found = new int[g.n];
		int visited = 0;
		while (length > 0) {
			if ((++visited & 0xfff) == 0 && cancelled.getAsBoolean()) return false;
			int node = queue[head];
			head = (head+1) % g.n;
			length--;
			queued[node] = false;

			int current = membership[node];
			double nodeWeight = g.nodeWeights[node];
			totals[current] -= nodeWeight;
			if (--sizes[current] == 0) empty[emptyCount++] = current;

			int foundCount = findLinks(g, node, membership, links, found);
			int best = current;
			double bestGain = links[current] - resolution*nodeWeight*totals[current];
			double tolerance = 1e-12 * Math.max(1e-300, Math.abs(bestGain));
			for (int i = 0; i < foundCount; i++) {
				int community = found[i];
				double gain = links[community] - resolution*nodeWeight*totals[community];
				if (gain > bestGain + tolerance) {
					best = community;
					bestGain = gain;
				}
			}
			// An empty community
			if (-tolerance > bestGain)
				best = empty[emptyCount-1];
			for (int i = 0; i < foundCount; i++) links[found[i]] = 0.0;

			if (sizes[best] == 0) {
				// This is either the last one, or the one that we just added
				emptyCount--;
			}
			sizes[best]++;
			totals[best] += nodeWeight;
			membership[node] = best;

			if (best != current) {
				for (int i = g.offsets[node]; i < g.offsets[node+1]; i++) {
					int neighbor = g.neighbors[i];
					if (!queued[neighbor] && membership[neighbor] != best) {
						queued[neighbor] = true;
						queue[(head+length) % g.n] = neighbor;
						length++;
					}
				}
			}
		}
		return true;
	}

	/** 
	 * Get the total weight of the edges from a node to each of the communities
	 *
	 * @param links must be 0, and set to the weights
	 * @param found set to the communities
	 * @return the number of communities
	 */
	private static int findLinks(Graph g, int node, int[] membership, double[] links, int[] found) {
		int count = 0;
		for (int i = g.offsets[node]; i < g.offsets[node+1]; i++) {
			int community = membership[g.neighbors[i]];
			if (links[community] == 0.0) found[count++] = community;
			links[community] += g.weights[i];
		}
		return count;
	}

	/**
	 * Split each community into smaller ones that are well connected
	 */
	private int[] refine(Graph g, int[] membership, int communities) {
		double[] communityTotals = new double[communities];
		for (int i = 0; i < g.n; i++)
			communityTotals[membership[i]] += g.nodeWeights[i];

		int[] refined = singletons(g.n);
		double[] totals = g.nodeWeights.clone();
		boolean[] single = new boolean[g.n];
		Arrays.fill(single, true);
		// The weight of the edges between each refined community and the rest of its community
		double[] external = new double[g.n];
		for (int i = 0; i < g.n; i++)
			for (int j = g.offsets[i]; j < g.offsets[i+1]; j++)
				if (membership[g.neighbors[j]] == membership[i])
					external[i] += g.weights[j];

		double[] links = new double[g.n];
		int[] found = new int[g.n];
		double[] gains = new double[g.n];
		int visited = 0;
		for (int node: shuffled(g.n)) {
			if ((++visited & 0xfff) == 0 && cancelled.getAsBoolean()) return null;
			double nodeWeight = g.nodeWeights[node];
			double communityTotal = communityTotals[membership[node]];
			if (!single[node] || external[node] < resolution*nodeWeight*(communityTotal-nodeWeight))
				continue;

			int count = 0;
			for (int i = g.offsets[node]; i < g.offsets[node+1]; i++) {
				int neighbor = g.neighbors[i];
				if (membership[neighbor] != membership[node]) continue;
				if (links[refined[neighbor]] == 0.0) found[count++] = refined[neighbor];
				links[refined[neighbor]] += g.weights[i];
			}

			// Choose one that is well connected and wouldn't make things worse.  Better ones are more likely.
			double maxGain = 0.0;
			for (int i = 0; i < count; i++) {
				int community = found[i];
				gains[i] = links[community] - resolution*nodeWeight*totals[community];
				if (external[community] < resolution*totals[community]*(communityTotal-totals[community]))
					gains[i] = -1.0;
				maxGain = Math.max(maxGain, gains[i]);
			}
			// Staying where it is
			double sum = probability(0.0, maxGain);
			for (int i = 0; i < count; i++)
				if (gains[i] >= 0.0) sum += probability(gains[i], maxGain);
			double choice = random.nextDouble()*sum - probability(0.0, maxGain);
			int best = -1;
			for (int i = 0; i < count && choice >= 0.0; i++) {
				if (gains[i] < 0.0) continue;
				best = found[i];
				choice -= probability(gains[i], maxGain);
			}

			if (best >= 0) {
				external[best] += external[node] - 2*links[best];
				totals[best] += nodeWeight;
				refined[node] = best;
				single[best] = false;
			}
			for (int i = 0; i < count; i++) links[found[i]] = 0.0;
		}
		return renumber(refined);
	}

	private double probability(double gain, double maxGain) {
		if (gain == maxGain) return 1.0;
		return beta > 0.0 ? Math.exp((gain-maxGain)/beta) : 0.0;
	}

	/** Make a network with one node for each community */
	private static Graph aggregate(Graph g, int[] membership, int communities) {
		double[] nodeWeights = new double[communities];
		int[] starts = new int[communities+1];
		for (int i = 0; i < g.n; i++) {
			nodeWeights[membership[i]] += g.nodeWeights[i];
			starts[membership[i]+1]++;
		}
		for (int i = 0; i < communities; i++) starts[i+1] += starts[i];
		int[] members = new int[g.n];
		int[] next = Arrays.copyOf(starts, communities);
		for (int i = 0; i < g.n; i++) members[next[membership[i]]++] = i;

		int[] sources = new int[g.neighbors.length/2];
		int[] targets = new int[sources.length];
		double[] weights = new double[sources.length];
		int edges = 0;
		double[] links = new double[communities];
		int[] found = new int[communities];
		for (int community = 0; community < communities; community++) {
			int count = 0;
			for (int m = starts[community]; m < starts[community+1]; m++) {
				int node = members[m];
				for (int i = g.offsets[node]; i < g.offsets[node+1]; i++) {
					int other = membership[g.neighbors[i]];
					// Only count each edge once
					if (other <= community) continue;
					if (links[other] == 0.0) found[count++] = other;
					links[other] += g.weights[i];
				}
			}
			for (int i = 0; i < count; i++) {
				sources[edges] = community;
				targets[edges] = found[i];
				weights[edges++] = links[found[i]];
				links[found[i]] = 0.0;
			}
		}
		return new Graph(communities, sources, targets, weights, edges, nodeWeights);
	}

	private static int[] singletons(int n) {
		int[] result = new int[n];
		for (int i = 0; i < n; i++) result[i] = i;
		return result;
	}

	private int[] shuffled(int n) {
		int[] result = singletons(n);
		for (int i = n-1; i > 0; i--) {
			int j = random.nextInt(i+1);
			int value = result[i];
			result[i] = result[j];
			result[j] = value;
		}
		return result;
	}

	/** Number the communities from 0 in the order that they are found */
	private static int[] renumber(int[] membership) {
		int[] numbers = new int[membership.length];
		Arrays.fill(numbers, -1);
		int[] result = new int[membership.length];
		int count = 0;
		for (int i = 0; i < membership.length; i++) {
			if (numbers[membership[i]] < 0) numbers[membership[i]] = count++;
			result[i] = numbers[membership[i]];
		}
		return result;
	}

	private static int count(int[] membership) {
		int max = -1;
		for (int community: membership) max = Math.max(max, community);
		return max+1;
	}

	private static int[] sortBySize(int[] membership) {
		int[] numbered = renumber(membership);
		int[] sizes = new int[count(numbered)];
		for (int community: numbered) sizes[community]++;
		List<Integer> order = new ArrayList<>();
		for (int i = 0; i < sizes.length; i++) order.add(i);
		order.sort((a, b) -> sizes[b] - sizes[a]);
		int[] ranks = new int[sizes.length];
		for (int i = 0; i < ranks.length; i++) ranks[order.get(i)] = i;
		for (int i = 0; i < numbered.length; i++) numbered[i] = ranks[numbered[i]];
		return numbered;
	}
}
