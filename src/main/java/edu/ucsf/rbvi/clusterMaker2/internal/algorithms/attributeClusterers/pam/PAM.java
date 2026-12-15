package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.pam;

import java.util.Arrays;

import org.cytoscape.model.CyNetwork;

import edu.ucsf.rbvi.clusterMaker2.internal.api.CyMatrix;
import edu.ucsf.rbvi.clusterMaker2.internal.api.DistanceMetric;
import edu.ucsf.rbvi.clusterMaker2.internal.api.Matrix;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.Clusters;
import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers.hopach.types.KClusterable;



/**
 * Partitioning Around Medoids. Cluster data elements by aiming to minimize the average
 * dissimilarity of objects to their closest selected element (medoid).
 * Data elements are indexable.
 * Independent of Cytoscape.
 * NB   This class is an implementation of the PAM algorithm described in the course notes
 *      at <www.cs.umb.edu/cs738/pam1.pdf> (accessed 2012-07-31).
 *      There appears to be different variants of the PAM algorithm varying in details
 *      within the build and swap phases.
 *      The original algorithm is described in chapter 2 of Kaufman and Rousseeuw (1990),
 *      whose original Fortran code was translated and augmented as part of the cluster R package.
 *      The cluster results from current implementation can differ from the implementation 
 *      in R's cluster::pam. (See PAMTest for details.)
 * @author djh.shih
 * @comment
 *
 */
public class PAM implements KClusterable {
	
	protected CyMatrix data;
	protected DistanceMetric metric;
	protected Matrix distances;
	protected int nClusters;
	
	protected Clusters clusters;
	
	// ordered index of element subset
	// all immediate data and output should have the same size as idx
	// (only the input BaseMatrix data has the full original set of data elements)
	// (indexing of DistanceMatrix is handled by the class itself)
	int[] idx;
	
	// clustering cost, to be minimized
	double cost;
	
	// distance between element and closest medoid
	protected double[] nearestDistances;
	// distance between element and second closest medoid
	double[] nextNearestDistances;
	
	// nearest medoid of each element
	int[] nearestMedoids;
	// next-nearest medoid of each element 
	int[] nextNearestMedoids;
	
	// the current medoids, and whether each element is one of them
	int[] medoids;
	private boolean[] isMedoid;
	
	// copying the distances makes this much faster, but it isn't worth that much memory if there are too many
	private static final int MAX_COPIED = 4000;
	private double[][] rows;
	
	int maxSwaps = 1000;
	private CyNetwork network;
	
	public PAM(CyNetwork network, CyMatrix data, DistanceMetric metric) {
		this(data, metric, null, null);
		this.network = network;
	}
	
	public PAM(CyMatrix data, DistanceMetric metric, Matrix dists, int[] idx) {
		this.data = data;
		this.metric = metric;
		
		if (data == null || data.nRows() == 0) {
			throw new IllegalArgumentException("Data matrix is empty.");
		}
		
		if (idx == null) {
			// initially, use index all data elements in original order
			int m = data.nRows();
			idx = new int[m];
			for (int i = 0; i < m; ++i) {
				idx[i] = i;
			}
		}
		this.idx = idx;
		
		if (dists == null) {
			this.distances = data.getDistanceMatrix(metric);
			// this.distances = new DistanceMatrix(data, metric, idx);
		} else {
			this.distances = dists;
		}
		this.distances = distances.submatrix(idx);
		
		this.clusters = null;
	}

	//@Override
	public Clusters cluster(int k) {
		int n = size();
		if (n == 0) {
			throw new IllegalArgumentException("No data elements are indexed.");
		}
		if (k > n) {
			throw new IllegalArgumentException("Number of clusters must be less than the number of data elements.");
		} else if (k == n) {
			// build trivial single clusters
			return new Clusters(k);
		}
		
		this.nClusters = k;
		
		initialize();
		buildPhase();
		swapPhase();
		clusters = new Clusters(nearestMedoids, getCost());
		
		return clusters;
	}

	/**
	 * Size. Number of data elements.
	 */
	public int size() {
		return idx.length;
	}
	
	/**
	 * Calculate the clustering cost: sum of distances to cluster medoids.
	 * @return cost
	 */
	private double getCost() {
		double c = 0;
		for (int i = 0; i < nearestDistances.length; ++i) {
			c += nearestDistances[i];
		}
		return c;
	}
	
	private void initialize() {
		int m = size();
		nearestDistances = new double[m];
		nextNearestDistances = new double[m];
		nearestMedoids = new int[m];
		nextNearestMedoids = new int[m];
		
		
		medoids = new int[0];
		isMedoid = new boolean[m];
		if (rows == null && m <= MAX_COPIED) {
			double[][] copy = new double[m][m];
			for (int ii = 0; ii < m; ++ii)
				for (int jj = 0; jj < m; ++jj)
					copy[ii][jj] = distances.doubleValue(ii, jj);
			rows = copy;
		}
		
		for (int ii = 0; ii < m; ++ii) {
			// initialize distances to infinity
			nearestDistances[ii] = nextNearestDistances[ii] = Double.POSITIVE_INFINITY;
			// initialize medoids to non-valid indices, s.t. unexpected bugs trigger indexing error
			nearestMedoids[ii] = nextNearestMedoids[ii] = -1;
		}
	}
	
	/**
	 * Get the distances from an element to all of the elements.
	 * @param buffer used if the distances weren't copied
	 */
	private double[] getRow(int ii, double[] buffer) {
		if (rows != null) return rows[ii];
		for (int jj = 0; jj < buffer.length; ++jj)
			buffer[jj] = distances.doubleValue(ii, jj);
		return buffer;
	}
	
	/**
	 * BUILD phase. Select a initial set of k medoids.
	 */
	private void buildPhase() {
		int m = size();
		double[] buffer = new double[m];
		
		// select first medoid
		
		// find element with minimum total distance to all other elements
		double minDistance = Double.MAX_VALUE;
		int minIndex = -1;
		for (int ii = 0; ii < m; ++ii) {
			// sum distances to all other elements
			// assume distance to itself is 0
			double d = 0;
			for (double distance: getRow(ii, buffer))
				d += distance;
			if (d < minDistance) {
				minDistance = d;
				minIndex = ii;
			}
		}

		// add element to medoid set
		addMedoid(minIndex);
		
		// select remaining k - 1 medoids
		for (int kk = 1; kk < nClusters; ++kk) {
			double maxGain = Double.NEGATIVE_INFINITY;
			int maxIndex = -1;
		
			// consider each i as medoid candidate
			for (int ii = 0; ii < m; ++ii) {
				if (isMedoid[ii]) continue;
				double[] row = getRow(ii, buffer);
				double gain = 0;
				// for each j != i, calculate the gain (it's 0 for medoids)
				for (int jj = 0; jj < m; ++jj) {
					// if selected, i will be the new nearest neighbour of j
					if (nearestDistances[jj] > row[jj] && jj != ii)
						gain += nearestDistances[jj] - row[jj];
				}
				// select candidate with maximum gain
				if (gain > maxGain) {
					maxGain = gain;
					maxIndex = ii;
				}
			}
			// add element to medoid set
			addMedoid(maxIndex);
		}
	}
	
	/**
	 * SWAP phase. Attempt to improve clustering quality by exchanging medoids with non-medoids.
	 * 
	 * This finds the same swaps as the original algorithm, but considers all of the medoids at once for each
	 * candidate.  See: Schubert E, Rousseeuw PJ (2019). Faster k-Medoids Clustering: Improving the PAM, CLARA,
	 * and CLARANS Algorithms. SISAP 2019, 171-187.
	 */
	private void swapPhase() {
		// The BUILD phase always finds the best one
		if (nClusters == 1) return;
		
		int m = size();
		double[] buffer = new double[m];
		// index of the nearest medoid in medoids, for each element
		int[] nearest = new int[m];
		int[] position = new int[m];
		double[] changes = new double[nClusters];
		
		// Ignore changes that are only rounding errors, because they could go on forever.  The cost can't be used
		// for this, because all of the nearest distances could be rounding errors (and even negative).
		double minChange = 0;
		for (double d: getRow(medoids[0], buffer)) minChange += 1e-12 * Math.abs(d);
		
		while (true) {
			for (int c = 0; c < nClusters; ++c) position[medoids[c]] = c;
			for (int jj = 0; jj < m; ++jj) nearest[jj] = position[nearestMedoids[jj]];
			
			double bestChange = -minChange;
			int bestc = -1, besthh = -1;
			
			for (int hh = 0; hh < m; ++hh) {
				if (isMedoid[hh]) continue;
				double[] row = getRow(hh, buffer);
				
				// change in the distance to the nearest medoid if h is added, no matter which medoid is removed
				double shared = 0;
				// additional change for the elements of each medoid if it is removed
				Arrays.fill(changes, 0);
				for (int jj = 0; jj < m; ++jj) {
					double d = row[jj];
					double change = d - nearestDistances[jj];
					if (change < 0) {
						// h will become the nearest neighbour
						shared += change;
					} else {
						// either h or the current next-nearest will be promoted to nearest
						changes[nearest[jj]] += Math.min(d, nextNearestDistances[jj]) - nearestDistances[jj];
					}
				}
				for (int c = 0; c < nClusters; ++c) {
					if (changes[c] + shared < bestChange) {
						bestChange = changes[c] + shared;
						bestc = c;
						besthh = hh;
					}
				}
			}
			if (besthh < 0) break;
			swap(besthh, bestc);
		}
	}
	
	private void addMedoid(int add) {
		medoids = Arrays.copyOf(medoids, medoids.length+1);
		medoids[medoids.length-1] = add;
		isMedoid[add] = true;
		updateNearest(add, -1);
	}
	
	/**
	 * @param add element to add to the medoids
	 * @param c index of the medoid to remove
	 */
	private void swap(int add, int c) {
		int remove = medoids[c];
		medoids[c] = add;
		isMedoid[add] = true;
		isMedoid[remove] = false;
		updateNearest(add, remove);
	}
	
	/**
	 * Update nearest and next-nearest distances.
	 * Does not check whether {@code added} or {@ removed} have been added to or removed from the medoid set.
	 * FIXME  optimize
	 * @param added Index of element added to medoid set (-1 for none)
	 * @param removed Index of element removed from medoid set (-1 for none)
	 */
	private void updateNearest(int added, int removed) {
		int m = size();
		
		if (removed >= 0) {
			// removed index is valid
			
			// check if the removed medoid is the nearest or next-nearest of any element
			for (int ii = 0; ii < m; ++ii) {
				if (nearestMedoids[ii] == removed) {
					// promote next-nearest to nearest
					nearestMedoids[ii] = nextNearestMedoids[ii];
					nearestDistances[ii] = nextNearestDistances[ii];
					// find new next-nearest
					updateNextNearest(ii);
				} else if (nextNearestMedoids[ii] == removed) {
					// find new next-nearest
					updateNextNearest(ii);
				}
			}
			
		}

		if (added >= 0) {
			// added index is valid
			
			// check if any nearest distance improves
			for (int ii = 0; ii < m; ++ii) {
				double d = distances.doubleValue(ii, added);
				if (d < nearestDistances[ii]) {
					// element i is nearer to added medoid than previous nearest: update
					double oldDistance = nearestDistances[ii];
					int oldMedoid = nearestMedoids[ii];
					nearestMedoids[ii] = added;
					nearestDistances[ii] = d;
					// pump nearest distance to next-nearest distance
					nextNearestMedoids[ii] = oldMedoid;
					nextNearestDistances[ii] = oldDistance;
				} else if (d < nextNearestDistances[ii]) {
					// element i is nearer to added medoid than previous next-nearest: update
					nextNearestMedoids[ii] = added;
					nextNearestDistances[ii] = d;
				}
			}
			
		}
	}
	
	/**
	 * Update next nearest for element i.
	 * Assume nearest medoid is already set.
	 * @param ii element index to be updated
	 */
	private void updateNextNearest(int ii) {
		int nearestMedoid = nearestMedoids[ii];
		
		// find the next-nearest
		double minDistance = Double.POSITIVE_INFINITY;
		int nextNearestMedoid = -1;
		for (int jj: medoids) {
			// ignore if j is the nearestMedoid, since we are interested in the next-nearest
			if (jj == nearestMedoid) continue;
			if (distances.doubleValue(ii, jj) < minDistance) {
				minDistance = distances.doubleValue(ii, jj);
				nextNearestMedoid = jj;
			}
		}
	
		// update
		nextNearestDistances[ii] = minDistance;
		nextNearestMedoids[ii] = nextNearestMedoid;
	}

}
