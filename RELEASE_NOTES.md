# clusterMaker2 release notes

## 2.5.0

* **Biclustering is back**, with four algorithms: Cheng & Church, BiMine, BicFinder and the new spectral biclustering. The first three had been turned off since 2017 because they were too slow; they are now much faster and give correct results.
  * **Spectral biclustering** (new, after Kluger et al., 2003) divides the nodes into groups and the columns into groups, so that each pair forms a bicluster. Its results match scikit-learn's. It handles 20,000 nodes and 50 columns in about 3 s.
  * **Speed**: BicFinder on 1,000 rows went from over 200 s to under a second, and Cheng & Church on 10,000 rows from 179 s to 22 s.
  * **Fixes**: BiMine and BicFinder computed Spearman correlations wrongly; "Use only selected nodes" was ignored by all three; Cheng & Church filled missing values with 0 and gave different results each run; BiMine put every node in cluster 0 and reported single nodes as biclusters.
  * **BiMine** has a new setting, "Minimum number of columns in a bicluster" (default 3), and stops with a message instead of running out of memory when there are too many candidates.
  * **Heat map**: each bicluster's nodes are shown against its columns as a block, with every value filled in, so the biclusters stand out from the values around them. The bicluster commands now also return their biclusters as JSON.
* **Fuzzifier**: much faster, with the same results. A network with 4,000 nodes took 111 s and now takes 0.25 s; one with 100,000 nodes takes about 3 s. It also needs much less memory, because it only reads the edges.
* **Fuzzifier**: with "Use only selected nodes", cluster members that aren't selected are now left out of the calculation. Before, they gave wrong distances.
* **Fuzzifier and fuzzy c-means commands**: the JSON result no longer fails with an error when cluster numbers have gaps.
* **MCL**: works on large networks, with the same results. It used a dense matrix that needs memory for every pair of nodes, so a network with 30,000 nodes ran out of memory; it now only reads the edges. A network with 30,000 nodes and 120,000 edges takes about 17 s, and one with 100,000 nodes takes about 90 s. Smaller networks are also faster (20,000 nodes: 20 s before, 10 s now). How long MCL takes still depends on how much the matrix fills in: networks without much cluster structure take longer and need more memory.
* Updated the iText library, which writes PDF files, to 5.5.13.3, and removed the unused commons-io library. Both had known security problems, in parts that clusterMaker2 doesn't use.

## 2.4.0

This release adds new algorithms and tree cutting, makes many algorithms much faster, and fixes bugs that gave wrong results. Because of those fixes, **some results will differ from 2.3.4**; see "Results that will change" below.

**This version needs Cytoscape 3.10 or later** (Java 17). On Cytoscape 3.9, keep using 2.3.4.

### New features

* **HDBSCAN**: a new node column clusterer that finds the number of clusters itself and leaves noise nodes unassigned. (`cluster hdbscan`)
* **Leiden**: runs inside Cytoscape, so it doesn't need the remote server. Supports modularity and CPM. (`cluster leidenlocal`)
* **UMAP**: also runs inside Cytoscape. (`clusterdimreduce umaplocal`) The server versions of Leiden and UMAP are still available, marked "(remote)".
* **Tree cutting**: the tree view can cut the row tree into colored groups, either automatically, by number of groups, or by dragging a line. Groups can be renamed and saved to a node column, and the saved cut is kept in the session.
* **Ward's linkage** for hierarchical clustering of node columns, with Euclidean distance.
* **t-SNE on the graphics card**: exact t-SNE uses OpenCL through Cytoscape for networks with at least 1,000 nodes. This can be turned off in the t-SNE dialog.

### Faster

Times are from one 8-core computer and will vary.

| Algorithm | 2.3.4 | 2.4.0 |
|---|---|---|
| MCL, yeast network with 2,401 nodes and 16,218 edges | 31 s | 0.15 s |
| Hierarchical, average linkage, 4,000 nodes | 6.6 s | 0.6 s |
| PAM, 1,500 nodes, 20 clusters | 2.3 s | 0.06 s |
| Spearman distances, 1,500 nodes | 0.21 s | 0.02 s |
| t-SNE (Barnes-Hut), 5,000 nodes, each iteration | 12 ms | 3.6 ms |
| t-SNE (exact), 2,000 nodes, each iteration | 76 ms | 6 ms, or 0.6 ms on a graphics card |

### Results that will change

* **Hierarchical**: the selected linkage is now used. Average linkage was always used before.
* **Hierarchical with edge columns**: pairs of nodes without an edge no longer spoil the tree with average or maximum linkage. Centroid linkage now gives an error for symmetric edge data, because it needs node columns.
* **HOPACH**: several bugs made most results wrong, often giving too many clusters. These are fixed.
* **k-means, k-medoid, PAM and HOPACH**: the selected distance metric and "Use only selected nodes" are no longer ignored.
* **k-means**: Bray-Curtis, Canberra, Chebyshev and Minkowski distances now compare nodes with the cluster centers.
* **k-medoid**: it now chooses the correct cluster centers.
* **Silhouettes**: single-node clusters were counted twice. Average silhouettes, and numbers of clusters chosen from them, may change.
* **MCL and other network clusterers**: running again by command with a different edge column no longer reuses the first column.
* **t-SNE**: errors in the exact method are fixed, so layouts will look different.
* **Spearman's rank correlation**: missing values no longer cause errors or compare the wrong columns.
* **Remote dimensionality reduction**: nodes with missing values are now left out, with a warning, instead of being sent as 0.

Where values are tied, equally good clusters or trees may also be chosen or numbered differently.

### Other fixes

* k-means, k-medoid and PAM no longer run forever on some data.
* "Initialize near center" no longer causes an error in k-means and k-medoid.
* HOPACH no longer fails on some small selections, and its command no longer reports an error when it succeeds.
* k-means JSON results include every cluster.
* The MCL "Maximum number of threads" setting is used.
* Mistyped linkage or metric names in commands give an error listing the valid names.
* Closed tree views and heat maps no longer log errors.
* Trees with large distances are drawn at full scale.
