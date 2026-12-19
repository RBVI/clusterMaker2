package edu.ucsf.rbvi.clusterMaker2.internal.treeview.dendroview;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Observable;
import java.util.Observer;

import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import edu.ucsf.rbvi.clusterMaker2.internal.treeview.TreeSelectionI;

/**
 * Shows the label of each of the groups from a TreeCut, lined up with the rows of the group
 */
class TreeCutLabelView extends JPanel implements Observer {
	private static final int BAR_WIDTH = 6;

	private final TreeCut cut;
	private final MapContainer map;
	private TreeSelectionI selection = null;

	TreeCutLabelView(TreeCut cut, MapContainer map) {
		this.cut = cut;
		this.map = map;
		setBackground(Color.white);
		setPreferredSize(new Dimension(90, 10));
		setToolTipText("");
		setVisible(false);
		cut.addObserver(this);
		map.addObserver(this);

		addMouseListener(new MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				TreeCut.Group group = groupAt(e.getY());
				if (group == null || !SwingUtilities.isLeftMouseButton(e)) return;
				if (e.getClickCount() == 1)
					select(group);
				else if (e.getClickCount() == 2)
					rename(group);
			}
		});
	}

	void setSelection(TreeSelectionI selection) {
		this.selection = selection;
	}

	@Override
	public void update(Observable o, Object arg) {
		boolean visible = !cut.getGroups().isEmpty();
		if (visible != isVisible()) {
			setVisible(visible);
			if (getParent() != null)
				getParent().revalidate();
		}
		repaint();
	}

	@Override
	public String getToolTipText(MouseEvent e) {
		TreeCut.Group group = groupAt(e.getY());
		if (group == null) return null;
		return group.getLabel()+" ("+group.getSize()+(group.getSize() == 1 ? " row" : " rows")
		       +"): click to select, double-click to rename";
	}

	private TreeCut.Group groupAt(int y) {
		int index = map.getIndex(y);
		for (TreeCut.Group group: cut.getGroups())
			if (index >= group.getMinIndex() && index <= group.getMaxIndex())
				return group;
		return null;
	}

	private void select(TreeCut.Group group) {
		if (selection == null) return;
		selection.deselectAllIndexes();
		selection.selectIndexRange(group.getMinIndex(), group.getMaxIndex());
		selection.setSelectedNode(group.getId());
		selection.notifyObservers();
	}

	private void rename(TreeCut.Group group) {
		String label = (String)JOptionPane.showInputDialog(this, "Label for this group:", "Group Label",
		                                                   JOptionPane.PLAIN_MESSAGE, null, null, group.getLabel());
		// An unchanged default label should still follow the numbering
		if (label != null && !label.equals(group.getLabel()))
			cut.setLabel(group.getId(), label);
	}

	@Override
	protected void paintComponent(Graphics g) {
		super.paintComponent(g);
		((Graphics2D)g).setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, 
		                                 RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		FontMetrics metrics = g.getFontMetrics();
		int lastLabel = Integer.MIN_VALUE;
		for (TreeCut.Group group: cut.getGroups()) {
			int top = map.getPixel(group.getMinIndex());
			int bottom = map.getPixel(group.getMaxIndex()+1);
			if (bottom < 0 || top > getHeight()) continue;

			g.setColor(group.getColor());
			// Leave a gap between groups if there's enough room
			g.fillRect(2, top, BAR_WIDTH, Math.max(1, bottom-top > 3 ? bottom-top-1 : bottom-top));

			// Center the label in the part that's visible, and skip it if it would cover another one
			int middle = (Math.max(top, 0) + Math.min(bottom, getHeight()))/2;
			int labelTop = middle - metrics.getHeight()/2;
			if (labelTop < lastLabel) continue;
			lastLabel = labelTop + metrics.getHeight();
			g.setColor(Color.black);
			g.drawString(fit(group.getLabel(), metrics, getWidth()-BAR_WIDTH-8), 
			             BAR_WIDTH+6, labelTop + metrics.getAscent());
		}
	}

	private static String fit(String label, FontMetrics metrics, int width) {
		if (metrics.stringWidth(label) <= width) return label;
		int length = label.length();
		while (length > 0 && metrics.stringWidth(label.substring(0, length)+"...") > width)
			length--;
		return label.substring(0, length)+"...";
	}
}
