package com.jujutsu.tsne;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

import java.util.Random;

import org.cytoscape.work.TaskMonitor;
import org.junit.Test;

import com.jujutsu.tsne.barneshut.BHTSne;

import edu.ucsf.rbvi.clusterMaker2.internal.algorithms.dimensionalityReduction.tSNEWrapper.tSNEContext;

public class FastTSneTest {
	private static final int N = 300;

	// Three groups
	private static double[][] makeData(double scale, double offset) {
		Random random = new Random(1);
		double[][] data = new double[N][4];
		for (int i = 0; i < N; i++)
			for (int j = 0; j < 4; j++)
				data[i][j] = offset + scale*(random.nextGaussian() + (i%3 == j ? 10 : 0));
		return data;
	}

	private static void checkGroups(TSne tsne, double[][] data) {
		tSNEContext context = new tSNEContext();
		context.iterations = 500;
		context.perplexity = 10;
		context.setXin(data);
		double[][] result = tsne.tsne(context, mock(TaskMonitor.class));
		assertEquals(N, result.length);
		int same = 0;
		for (int i = 0; i < N; i++) {
			int closest = -1;
			double best = Double.POSITIVE_INFINITY;
			for (int j = 0; j < N; j++) {
				double distance = Math.hypot(result[i][0]-result[j][0], result[i][1]-result[j][1]);
				if (j != i && distance < best) {
					best = distance;
					closest = j;
				}
			}
			if (closest >= 0 && closest%3 == i%3) same++;
		}
		assertTrue("Only "+same, same >= 0.95*N);
	}

	@Test
	public void testGroups() {
		checkGroups(new FastTSne(), makeData(1, 0));
		checkGroups(new BHTSne(), makeData(1, 0));
	}

	/** The probabilities used to all become 0 (and then NaN) */
	@Test
	public void testLargeValues() {
		checkGroups(new FastTSne(), makeData(1000, 0));
	}

	/** This used to divide by the maximum, even if it was 0 */
	@Test
	public void testNegativeValues() {
		checkGroups(new BHTSne(), makeData(1, -100));
		double[][] data = makeData(1, -100);
		data[0] = new double[4];
		checkGroups(new BHTSne(), data);
	}

	@Test
	public void testGradient() {
		Random random = new Random(2);
		double[][] P = new double[N][N];
		double total = 0.0;
		for (int i = 0; i < N; i++)
			for (int j = 0; j < i; j++)
				total += 2*(P[i][j] = P[j][i] = random.nextDouble());
		double[] Y = new double[2*N];
		for (int i = 0; i < Y.length; i++) Y[i] = random.nextGaussian();
		for (double[] row: P)
			for (int j = 0; j < N; j++) row[j] /= total;

		double[] gradient = new double[2*N];
		Gradient.onProcessors(P, 2).compute(Y, 1.0, gradient);
		for (int i = 0; i < Y.length; i += 37) {
			double step = 1e-5;
			double[] higher = Y.clone();
			higher[i] += step;
			double[] lower = Y.clone();
			lower[i] -= step;
			assertEquals((getCost(P, higher) - getCost(P, lower)) / (2*step), gradient[i], 1e-7);
		}
	}

	private static double getCost(double[][] P, double[] Y) {
		double sum = 0.0;
		double cost = 0.0;
		for (int i = 0; i < N; i++) {
			for (int j = 0; j < N; j++) {
				if (i == j) continue;
				double distance = 1 + Math.pow(Y[2*i]-Y[2*j], 2) + Math.pow(Y[2*i+1]-Y[2*j+1], 2);
				sum += 1/distance;
				cost += P[i][j]*Math.log(P[i][j]*distance);
			}
		}
		return cost + Math.log(sum);
	}
}
