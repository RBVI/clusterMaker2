package com.jujutsu.tsne;

import static com.jujutsu.utils.MatrixOps.mean;
import static com.jujutsu.utils.MatrixOps.rnorm;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Arrays;
import java.util.stream.IntStream;

import com.jujutsu.tsne.barneshut.TSneConfiguration;

import org.cytoscape.work.TaskMonitor;
/**
*
* Author: Leif Jonsson (leif.jonsson@gmail.com)
* 
* This is a Java implementation of van der Maaten and Hintons t-sne 
* dimensionality reduction technique that is particularly well suited 
* for the visualization of high-dimensional datasets
*
*/
public class FastTSne implements TSne {
	protected volatile boolean abort = false;
	TaskMonitor monitor;
	TSneConfiguration config;
	private final Gradient.Factory gradientFactory;

	public FastTSne() {
		this(Gradient::onProcessors);
	}

	public FastTSne(Gradient.Factory gradientFactory) {
		this.gradientFactory = gradientFactory;
	}

	public static double[][] readBinaryDoubleMatrix(int rows, int columns, String fn) throws FileNotFoundException, IOException {
		File matrixFile = new File(fn);
		double [][] matrix = new double[rows][columns];
		try (DataInputStream dis =
				new DataInputStream(new BufferedInputStream(new FileInputStream(matrixFile.getAbsolutePath())))) {
			for (int i = 0; i < matrix.length; i++) {
				for (int j = 0; j < matrix[0].length; j++) {
					matrix[i][j] = dis.readDouble();
				}
			}
		}
		return matrix;
	}

	//
	@Override
	public double [][] tsne(TSneConfiguration config, TaskMonitor monitor) {
		double[][] X      = config.getXin();
		int no_dims       = config.getOutputDims();
		int initial_dims  = config.getInitialDims(); 
		double perplexity = config.getPerplexity();
		int max_iter      = config.getMaxIter();
		boolean use_pca   = config.usePca();
		this.monitor      = monitor;
		this.config       = config;

		String IMPLEMENTATION_NAME = this.getClass().getSimpleName();
		// System.out.println("X:Shape is = " + X.length + " x " + X[0].length);
		monitor.showMessage(TaskMonitor.Level.INFO, "Running " + IMPLEMENTATION_NAME + ".");
		long end = System.currentTimeMillis();
		long start = System.currentTimeMillis();
		long total = System.currentTimeMillis();
		// Initialize variables
		if(use_pca && X[0].length > initial_dims && initial_dims > 0) {
			monitor.showMessage(TaskMonitor.Level.INFO, "Using PCA to reduce dimensions");
			PrincipalComponentAnalysis pca = new PrincipalComponentAnalysis();
			X = pca.pca(X, initial_dims);
			monitor.showMessage(TaskMonitor.Level.INFO, "X:Shape after PCA is = " + X.length + " x " + X[0].length);

		}
		int n = X.length;
		double momentum = .5;
		double initial_momentum = 0.5;
		double final_momentum   = 0.8;
		int eta                 = 500;
		double min_gain         = 0.01;
		double [] Y          = new double[n*no_dims];
		double [][] initial  = getInitialSolution(n, no_dims);
		for (int i = 0; i < n; i++)
			System.arraycopy(initial[i], 0, Y, i*no_dims, no_dims);
		double [] dY         = new double[n*no_dims];
		double [] iY         = new double[n*no_dims];
		double [] gains      = new double[n*no_dims];
		Arrays.fill(gains, 1.0);

		if (config.cancelled())
			return null;

		// Compute P-values
		double [][] P        = x2p(X, 1e-5, perplexity); // P = n x n

		if (config.cancelled())
			return null;

		// Make it symmetric, with a total of 1
		double total_P = 0.0;
		for (double[] row: P)
			for (double value: row)
				total_P += value;
		for (int i = 0; i < n; i++) {
			for (int j = 0; j <= i; j++)
				P[i][j] = P[j][i] = Math.max((P[i][j] + P[j][i]) / (2.0*total_P), 1e-12);
		}

		monitor.showMessage(TaskMonitor.Level.INFO, "Y:Shape is = " + n + " x " + no_dims);

		try (Gradient gradient = gradientFactory.create(P, no_dims)) {
			double progress = 0.0;
			for (int iter = 0; iter < max_iter && !abort; iter++) {
				if (config.cancelled())
					return null;
				progress = (double)iter/(double)max_iter;
				monitor.setProgress(progress);

				// Lie about the P-values at first
				double exaggeration = iter <= 100 ? 4.0 : 1.0;
				// Compute current value of cost function
				double C = iter % 100 == 0 ? getCost(P, Y, no_dims, exaggeration) : 0.0;

				gradient.compute(Y, exaggeration, dY);

				// Perform the update
				if (iter < 20)
					momentum = initial_momentum;
				else
					momentum = final_momentum;

				for (int i = 0; i < Y.length; i++) {
					if ((dY[i] > 0.0) == (iY[i] > 0.0))
						gains[i] *= 0.8;
					else
						gains[i] += 0.2;
					gains[i] = Math.max(gains[i], min_gain);
					iY[i] = momentum*iY[i] - eta*gains[i]*dY[i];
					Y[i] += iY[i];
				}
				for (int d = 0; d < no_dims; d++) {
					double mean = 0.0;
					for (int i = d; i < Y.length; i += no_dims) mean += Y[i];
					mean /= n;
					for (int i = d; i < Y.length; i += no_dims) Y[i] -= mean;
				}

				if (iter % 100 == 0)   {
					end = System.currentTimeMillis();
					 monitor.showMessage(TaskMonitor.Level.INFO,
					 				String.format("Iteration %d: error is %f (100 iterations in %4.2f seconds)\n", iter, C, (end - start) / 1000.0));
					if(C < 0) {
						monitor.showMessage(TaskMonitor.Level.WARN, "Warning: Error is negative, this is usually a very bad sign!");
					}
					start = System.currentTimeMillis();
				}
			}
		}

		end = System.currentTimeMillis();
		monitor.showMessage(TaskMonitor.Level.INFO,
				String.format("Completed in %4.2f seconds)",(end-total)/1000.0));
		// Return solution
		double [][] result = new double[n][];
		for (int i = 0; i < n; i++)
			result[i] = Arrays.copyOfRange(Y, i*no_dims, (i+1)*no_dims);
		return result;
	}

	protected double [][] getInitialSolution(int n, int no_dims) {
		return rnorm(n, no_dims);
	}

	private static double getCost(double [][] P, double [] Y, int no_dims, double exaggeration) {
		int n = P.length;
		// The cost of each point, except for the total of num, which we don't have yet
		double [] costs = new double[n];
		double [] sums = new double[n];
		IntStream.range(0, n).parallel().forEach(i -> {
			for (int j = 0; j < n; j++) {
				if (j == i) continue;
				double distance = 1.0;
				for (int d = 0; d < no_dims; d++) {
					double diff = Y[i*no_dims + d] - Y[j*no_dims + d];
					distance += diff*diff;
				}
				double p = exaggeration * P[i][j];
				sums[i] += 1.0 / distance;
				costs[i] += p * Math.log(p * distance);
			}
		});
		double sum_num = 0.0;
		for (double value: sums) sum_num += value;
		double cost = 0.0;
		for (double value: costs) cost += value;
		return cost + exaggeration * Math.log(sum_num);
	}

	/**
	 * Compute the similarities of the points, using a Gaussian for each point with the desired perplexity
	 */
	double [][] x2p(double [][] X, double tol, double perplexity) {
		int n        = X.length;
		double [][] P = new double[n][n];
		double [] sigma = new double[n];
		double logU  = Math.log(perplexity);
		monitor.showMessage(TaskMonitor.Level.INFO, "Computing P-values for " + n + " points...");
		IntStream.range(0, n).parallel().forEach(i -> {
			if (config.cancelled())
				return;
			double [] D = new double[n];
			double min = Double.POSITIVE_INFINITY;
			for (int j = 0; j < n; j++) {
				for (int d = 0; d < X[i].length; d++) {
					double diff = X[i][d] - X[j][d];
					D[j] += diff*diff;
				}
				if (j != i) min = Math.min(min, D[j]);
			}
			// This doesn't change the result, but without it all of the values could be 0 for distant points
			for (int j = 0; j < n; j++) D[j] -= min;

			double beta = 1.0;
			double betamin = Double.NEGATIVE_INFINITY;
			double betamax = Double.POSITIVE_INFINITY;
			double Hdiff = setRow(P[i], D, i, beta) - logU;
			// Evaluate whether the perplexity is within tolerance
			for (int tries = 0; Math.abs(Hdiff) > tol && tries < 50; tries++) {
				if (Hdiff > 0) {
					betamin = beta;
					beta = Double.isInfinite(betamax) ? beta * 2 : (beta + betamax) / 2;
				} else {
					betamax = beta;
					beta = Double.isInfinite(betamin) ? beta / 2 : (beta + betamin) / 2;
				}
				Hdiff = setRow(P[i], D, i, beta) - logU;
			}
			sigma[i] = Math.sqrt(1.0 / beta);
		});

		monitor.showMessage(TaskMonitor.Level.INFO, "Mean value of sigma: " + mean(sigma));
		return P;
	}

	// Set the probabilities for a point and return the entropy
	private static double setRow(double [] P, double [] D, int i, double beta) {
		double sumP = 0.0;
		double sumDP = 0.0;
		for (int j = 0; j < P.length; j++) {
			P[j] = j == i ? 0.0 : Math.exp(-beta * D[j]);
			sumP += P[j];
			if (j != i) sumDP += D[j] * P[j];
		}
		for (int j = 0; j < P.length; j++) P[j] /= sumP;
		return Math.log(sumP) + beta * sumDP / sumP;
	}

	@Override
	public void abort() {
		abort = true;
	}

	/*
	public static void writeMatrix(String fileName, double[][] matrix) {
		String filePath = "/tmp/" + fileName;
		try{
			File file = new File(filePath);
			if(!file.exists()) {
				file.createNewFile();
			}
			PrintWriter writer = new PrintWriter(filePath, "UTF-8");
			writer.write(printMatrix(matrix));
			writer.close();
		}catch(IOException e){
			e.printStackTrace(System.out);
		}
	}

	public static String printMatrix(double[][] matrix) {
		StringBuilder sb = new StringBuilder();
		int nRows = matrix.length;
		int nColumns = matrix[0].length;
		sb.append("raw array("+nRows+", "+nColumns+")\n\t");
    for (int col = 0; col < nColumns; col++) {
      sb.append("null\t");
    }
    sb.append("\n");
    for (int row = 0; row < nRows; row++) {
      sb.append("null:\t"); //node.getIdentifier()
      for (int col = 0; col < nColumns; col++) {
        sb.append(""+matrix[row][col]+"\t");
      }
      sb.append("\n");
    }
    return sb.toString();

	}

	public static void writeMatrix(String fileName, double[] array) {
		String filePath = "/tmp/" + fileName;
		try{
			File file = new File(filePath);
			if(!file.exists()) {
				file.createNewFile();
			}
			PrintWriter writer = new PrintWriter(filePath, "UTF-8");
			writer.write(printMatrix(array));
			writer.close();
		}catch(IOException e){
			e.printStackTrace(System.out);
		}
	}

	public static String printMatrix(double[] array) {
		StringBuilder sb = new StringBuilder();
		int nRows = array.length;
		int nColumns = 1;
		sb.append("raw array("+nRows+", "+nColumns+")\n\t");
    sb.append("\n");
    for (int row = 0; row < nRows; row++) {
      sb.append("null:\t"+array[row]+"\n"); //node.getIdentifier()
    }
    return sb.toString();

	}

	public static void writeMatrix(String fileName, DMatrixRMaj matrix) {
		String filePath = "/tmp/" + fileName;
		try{
			File file = new File(filePath);
			if(!file.exists()) {
				file.createNewFile();
			}
			PrintWriter writer = new PrintWriter(filePath, "UTF-8");
			writer.write(printMatrix(matrix));
			writer.close();
		}catch(IOException e){
			e.printStackTrace(System.out);
		}
	}

	public static String printMatrix(DMatrixRMaj matrix) {
		StringBuilder sb = new StringBuilder();
		int nRows = matrix.getNumRows();
		int nColumns = matrix.getNumCols();
		sb.append("EJML Matrix("+nRows+", "+nColumns+")\n\t");
    for (int col = 0; col < nColumns; col++) {
      sb.append("null\t");
    }
    sb.append("\n");
    for (int row = 0; row < nRows; row++) {
      sb.append("null:\t"); //node.getIdentifier()
      for (int col = 0; col < nColumns; col++) {
        sb.append(""+matrix.get(row,col)+"\t");
      }
      sb.append("\n");
    }
    return sb.toString();

	}
	*/

}
