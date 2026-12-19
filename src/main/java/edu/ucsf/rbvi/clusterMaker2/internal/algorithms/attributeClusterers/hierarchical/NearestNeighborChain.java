package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hierarchical;

import java.util.Arrays;

/**
 * Hierarchical clustering using the nearest-neighbor chain algorithm, which takes O(n^2) time
 * where searching for the closest pair before each merge takes O(n^3).  It gives the same tree
 * for any linkage where merging two clusters can't bring them closer to a third one, which is
 * the case for average, maximum and Ward linkage, but not for centroid linkage.  If there are
 * tied distances there can be more than one valid tree, and the choice between them is arbitrary.
 *
 * See: Murtagh F (1983). A survey of recent advances in hierarchical clustering algorithms.
 * The Computer Journal 26(4): 354-359.
 */
class NearestNeighborChain {

	/**
	 * Cluster the rows of a distance matrix.
	 *
	 * @param distances the full, symmetric distance matrix.  This is modified.
	 * @param method the linkage: average, maximum, or Ward
	 * @return the merges, in order of increasing distance.  Children are either a row number, or
	 * -i-1 for the cluster that was created by merge i.
	 */
	static TreeNode[] cluster(double[][] distances, ClusterMethod method) {
		int nRows = distances.length;
		if (nRows < 2) return new TreeNode[0];

		TreeNode[] merges = new TreeNode[nRows-1];
		// A cluster is identified by one of its rows
		int[] size = new int[nRows];
		Arrays.fill(size, 1);
		// The rows that still identify a cluster
		int[] active = new int[nRows];
		for (int i = 0; i < nRows; i++) active[i] = i;
		int nActive = nRows;

		// Each cluster in the chain is the nearest neighbor of the one before it
		int[] chain = new int[nRows];
		int length = 0;

		for (int merge = 0; merge < merges.length; merge++) {
			if (length == 0)
				chain[length++] = active[0];

			// Extend the chain until the last two are each other's nearest neighbor
			int last;
			int nearest;
			double distance;
			while (true) {
				last = chain[length-1];
				double[] row = distances[last];
				// Starting with the previous cluster means it wins any tie, so we can't go in circles
				if (length > 1)
					nearest = chain[length-2];
				else
					nearest = active[0] != last ? active[0] : active[1];
				distance = row[nearest];
				for (int i = 0; i < nActive; i++) {
					int other = active[i];
					if (row[other] < distance && other != last) {
						distance = row[other];
						nearest = other;
					}
				}
				if (length > 1 && nearest == chain[length-2])
					break;
				chain[length++] = nearest;
			}
			length -= 2;

			merges[merge] = new TreeNode(last, nearest, distance);

			// The merged cluster takes over the row of "nearest"
			int kept = 0;
			for (int i = 0; i < nActive; i++) {
				int other = active[i];
				if (other == last) continue;
				active[kept++] = other;
				if (other == nearest) continue;
				double updated = update(method, distances[last][other], distances[nearest][other], distance,
				                        size[last], size[nearest], size[other]);
				distances[nearest][other] = updated;
				distances[other][nearest] = updated;
			}
			nActive = kept;
			size[nearest] += size[last];
		}

		return label(merges);
	}

	/**
	 * Get the distance from a cluster to the cluster created by merging a and b
	 */
	private static double update(ClusterMethod method, double toA, double toB, double aToB,
	                             double sizeA, double sizeB, double size) {
		switch (method) {
			case MAXIMUM_LINKAGE:
				return Math.max(toA, toB);
			case AVERAGE_LINKAGE:
				return (toA*sizeA + toB*sizeB)/(sizeA + sizeB);
			case WARD_LINKAGE:
				return Math.sqrt(((sizeA+size)*toA*toA + (sizeB+size)*toB*toB - size*aToB*aToB)/(sizeA+sizeB+size));
			default:
				throw new IllegalArgumentException("Can't use a nearest-neighbor chain for "+method);
		}
	}

	/**
	 * The chain doesn't find the merges in order, so sort them and then work out which
	 * cluster each of the rows belongs to at the time of each merge.
	 */
	private static TreeNode[] label(TreeNode[] merges) {
		Arrays.sort(merges, new NodeComparator());

		int[] parent = new int[merges.length+1];
		int[] label = new int[merges.length+1];
		for (int i = 0; i < parent.length; i++) {
			parent[i] = i;
			label[i] = i;
		}
		for (int merge = 0; merge < merges.length; merge++) {
			int left = find(parent, merges[merge].getLeft());
			int right = find(parent, merges[merge].getRight());
			merges[merge].setLeft(label[left]);
			merges[merge].setRight(label[right]);
			parent[left] = right;
			label[right] = -merge-1;
		}
		return merges;
	}

	private static int find(int[] parent, int row) {
		while (parent[row] != row) {
			parent[row] = parent[parent[row]];
			row = parent[row];
		}
		return row;
	}
}
