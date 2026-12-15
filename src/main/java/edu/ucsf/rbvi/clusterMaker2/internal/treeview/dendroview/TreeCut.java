package edu.ucsf.rbvi.clusterMaker2.internal.treeview.dendroview;

import java.awt.Color;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Observable;

import edu.ucsf.rbvi.clusterMaker2.internal.treeview.TreeDrawerNode;

/**
 * Cuts a tree into groups at a particular height, and colors the branches of each group.
 *
 * Heights are in the same units that the tree is drawn in: the leaves are at 1.0, and they
 * decrease towards the root.  Labels belong to the branch, so they are kept if the cut is
 * moved away and then back again.
 */
class TreeCut extends Observable {
	private static final double LEAF_HEIGHT = 1.0;

	// Red isn't included because it's used for the selection
	private static final Color[] COLORS = {
		new Color(0x1F77B4), new Color(0xE08214), new Color(0x2CA02C), new Color(0x9467BD), 
		new Color(0x8C564B), new Color(0x17A2B8), new Color(0xD65FAE), new Color(0x8A8A1A)
	};

	/** One of the branches that results from a cut */
	static class Group {
		private final TreeDrawerNode node;
		private final Color color;
		private final String label;

		private Group(TreeDrawerNode node, Color color, String label) {
			this.node = node;
			this.color = color;
			this.label = label;
		}

		String getId() { return node.getId(); }
		Color getColor() { return color; }
		String getLabel() { return label; }
		int getMinIndex() { return (int)node.getMinIndex(); }
		int getMaxIndex() { return (int)node.getMaxIndex(); }
		int getSize() { return getMaxIndex() - getMinIndex() + 1; }
	}

	private final TreeDrawer drawer;
	private TreeDrawerNode root = null;
	private final Map<TreeDrawerNode, Color> originalColors = new HashMap<>();
	// The height at which each of the merges gets split, starting from the root.
	// Cutting between splits[k-2] and splits[k-1] gives k groups.
	private double[] splits = new double[0];

	private Double height = null;
	private List<Group> groups = Collections.emptyList();
	private final Map<String, String> labels = new HashMap<>();

	TreeCut(TreeDrawer drawer) {
		this.drawer = drawer;
	}

	/** Must be called when the drawer gets a new tree */
	void treeChanged() {
		root = drawer.getRootNode();
		originalColors.clear();
		labels.clear();

		List<Double> heights = new ArrayList<>();
		if (root != null && !root.isLeaf()) {
			// A branch is only split if all of the branches above it are.  This matters when
			// a merge is closer to the root than its parent, which centroid linkage can do.
			Deque<TreeDrawerNode> remaining = new ArrayDeque<>();
			Map<TreeDrawerNode, Double> splitAt = new HashMap<>();
			remaining.push(root);
			while (!remaining.isEmpty()) {
				TreeDrawerNode node = remaining.pop();
				originalColors.put(node, node.getColor());
				if (node.isLeaf()) continue;
				double split = node.getCorr();
				if (node != root)
					split = Math.max(split, splitAt.get(node.getParent()));
				splitAt.put(node, split);
				heights.add(split);
				remaining.push(node.getLeft());
				remaining.push(node.getRight());
			}
		}
		splits = heights.stream().mapToDouble(Double::doubleValue).sorted().toArray();
		height = null;
		update();
	}

	/** True if there is a way to divide the tree into at least two groups */
	boolean canCut() {
		return splits.length > 0 && splits[0] < LEAF_HEIGHT;
	}

	/** The height of the cut, or null if the tree hasn't been cut */
	Double getHeight() {
		return height;
	}

	/** The groups in the order they're shown, which is empty if the tree hasn't been cut */
	List<Group> getGroups() {
		return groups;
	}

	void setHeight(double newHeight) {
		if (!canCut()) return;
		// Always leave at least two groups
		height = Math.min(Math.max(newHeight, Math.nextUp(splits[0])), LEAF_HEIGHT);
		update();
	}

	void clear() {
		height = null;
		update();
	}

	int getMaxGroups() {
		return splits.length + 1;
	}

	/**
	 * Cut the tree into a number of groups.  Tied heights make some numbers impossible, in
	 * which case we use the next possible number in the direction of the change.
	 */
	void setGroupCount(int count) {
		if (!canCut()) return;
		if (count < 2) {
			clear();
			return;
		}
		count = Math.min(count, getMaxGroups());
		int step = count < groups.size() ? -1 : 1;
		int possible = findPossible(count, step);
		if (possible < 0)
			possible = findPossible(count, -step);
		setHeight(heightFor(possible));
	}

	/**
	 * Cut the tree where there's the biggest relative difference between the distances of
	 * successive merges.  In simulations this found the right number of clusters more often
	 * than the absolute difference, which tends to be largest for the last few merges.
	 * Only considers up to about sqrt(n) groups, because the ratios get unreliable when the
	 * distances are small.
	 */
	void setAutomatic() {
		if (!canCut()) return;
		int limit = Math.min(splits.length, (int)Math.sqrt(splits.length+1) + 2);
		int best = -1;
		double bestRatio = 0;
		for (int count = 2; count <= limit; count++) {
			if (!isPossible(count)) continue;
			double ratio = (LEAF_HEIGHT - splits[count-2])/Math.max(LEAF_HEIGHT - splits[count-1], 1e-12);
			if (ratio > bestRatio) {
				bestRatio = ratio;
				best = count;
			}
		}
		if (best < 0)
			best = findPossible(2, 1);
		setHeight(heightFor(best));
	}

	/** Label a group.  A blank label goes back to the default */
	void setLabel(String id, String label) {
		if (label == null || label.trim().isEmpty())
			labels.remove(id);
		else
			labels.put(id, label.trim());
		update();
	}

	/** The labels that the user has provided, by the ID of the branch */
	Map<String, String> getLabels() {
		return Collections.unmodifiableMap(labels);
	}

	/** Convert to strings that can be used to restore the cut and its labels */
	List<String> save() {
		List<String> saved = new ArrayList<>();
		if (height == null) return saved;
		saved.add(height.toString());
		for (Map.Entry<String, String> label: labels.entrySet())
			saved.add(label.getKey()+"\t"+label.getValue());
		return saved;
	}

	void restore(List<String> saved) {
		if (saved == null || saved.isEmpty() || !canCut()) return;
		double newHeight;
		try {
			newHeight = Double.parseDouble(saved.get(0));
		} catch (NumberFormatException e) {
			return;
		}
		for (String label: saved.subList(1, saved.size())) {
			String[] parts = label.split("\t", 2);
			if (parts.length == 2)
				labels.put(parts[0], parts[1]);
		}
		setHeight(newHeight);
	}

	private double heightOfSplit(int i) {
		return i < splits.length ? splits[i] : LEAF_HEIGHT;
	}

	private boolean isPossible(int count) {
		return splits[count-2] < heightOfSplit(count-1);
	}

	private int findPossible(int count, int step) {
		for (; count >= 2 && count <= getMaxGroups(); count += step)
			if (isPossible(count)) return count;
		return -1;
	}

	private double heightFor(int count) {
		double above = splits[count-2];
		double below = heightOfSplit(count-1);
		double middle = (above + below)/2;
		return middle > above ? middle : below;
	}

	private void update() {
		for (Map.Entry<TreeDrawerNode, Color> entry: originalColors.entrySet())
			entry.getKey().setColor(entry.getValue());

		groups = new ArrayList<>();
		if (height != null) {
			List<TreeDrawerNode> branches = new ArrayList<>();
			Deque<TreeDrawerNode> remaining = new ArrayDeque<>();
			remaining.push(root);
			while (!remaining.isEmpty()) {
				TreeDrawerNode node = remaining.pop();
				if (node.isLeaf() || node.getCorr() >= height) {
					branches.add(node);
				} else {
					remaining.push(node.getLeft());
					remaining.push(node.getRight());
				}
			}
			branches.sort((a, b) -> Double.compare(a.getMinIndex(), b.getMinIndex()));
			for (TreeDrawerNode branch: branches) {
				Color color = COLORS[groups.size() % COLORS.length];
				String label = labels.getOrDefault(branch.getId(), "Group "+(groups.size()+1));
				groups.add(new Group(branch, color, label));
				colorBranch(branch, color);
			}
		}
		setChanged();
		notifyObservers();
	}

	private static void colorBranch(TreeDrawerNode branch, Color color) {
		Deque<TreeDrawerNode> remaining = new ArrayDeque<>(Arrays.asList(branch));
		while (!remaining.isEmpty()) {
			TreeDrawerNode node = remaining.pop();
			node.setColor(color);
			if (!node.isLeaf()) {
				remaining.push(node.getLeft());
				remaining.push(node.getRight());
			}
		}
	}
}
