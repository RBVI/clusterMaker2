package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.dimensionalityReduction.tSNEWrapper;

import org.cytoscape.cycl.CyCLBuffer;
import org.cytoscape.cycl.CyCLDevice;
import org.cytoscape.cycl.CyCLFactory;
import org.cytoscape.cycl.CyCLKernel;
import org.cytoscape.cycl.CyCLProgram;
import org.cytoscape.service.util.CyServiceRegistrar;
import org.cytoscape.work.TaskMonitor;

import com.jujutsu.tsne.Gradient;

/**
 * Computes the t-SNE gradient on a graphics card, using Cytoscape's OpenCL support (CyCL).
 *
 * Cytoscape before 3.10 doesn't have this version of CyCL, so nothing else should use the CyCL classes.
 */
class OpenCLGradient implements Gradient {
	// Copying the data takes longer than this saves for small networks
	static final int MIN_POINTS = 1000;
	// CyCL can't make buffers of 2GB or more
	private static final int MAX_POINTS = (int)Math.sqrt(Integer.MAX_VALUE / Float.BYTES);

	// CyCL keeps programs until Cytoscape exits, so change this if the program changes
	private static final String PROGRAM = "clusterMaker2.tSNE.1";
	private static final String KERNEL = "Gradient";

	private final int n;
	private final CyCLKernel kernel;
	private CyCLBuffer pBuffer;
	private CyCLBuffer yBuffer;
	private CyCLBuffer resultBuffer;
	private final float[] floatY;
	private final float[] result;

	/**
	 * @return a factory that uses the graphics card when it can, and the processors if not
	 */
	static Gradient.Factory getFactory(CyServiceRegistrar registrar, TaskMonitor monitor) {
		return (P, no_dims) -> {
			Gradient processors = Gradient.onProcessors(P, no_dims);
			if (registrar == null || no_dims != 2 || P.length < MIN_POINTS || P.length > MAX_POINTS)
				return processors;
			try {
				CyCLDevice device = getDevice(registrar);
				if (device == null)
					return processors;
				Gradient gradient = new OpenCLGradient(device, P);
				monitor.showMessage(TaskMonitor.Level.INFO, "Using OpenCL: " + device.getName());
				return new WithFallback(gradient, processors, monitor);
			} catch (RuntimeException | LinkageError | OutOfMemoryError e) {
				// The card may not have enough memory, or CyCL may be missing
				monitor.showMessage(TaskMonitor.Level.INFO, "Not using OpenCL: " + e);
				return processors;
			}
		};
	}

	private static CyCLDevice getDevice(CyServiceRegistrar registrar) {
		CyCLFactory factory;
		try {
			factory = registrar.getService(CyCLFactory.class);
		} catch (RuntimeException e) {
			return null; // Not available
		}
		if (factory == null || !factory.isInitialized() || factory.getDevices().isEmpty())
			return null;
		// The user can choose this in Cytoscape's OpenCL settings
		CyCLDevice device = factory.getDevice();
		// We can use the processors better without OpenCL
		return device.getType() == CyCLDevice.DeviceTypes.CPU ? null : device;
	}

	OpenCLGradient(CyCLDevice device, double[][] P) {
		n = P.length;
		CyCLProgram program = device.addProgram(PROGRAM, getClass().getResource("tSNE.cl"), 
		                                        new String[] {KERNEL}, null, false);
		kernel = program.getKernel(KERNEL);
		floatY = new float[n*2];
		result = new float[n*5];

		float[] floatP = new float[n*n];
		for (int i = 0; i < n; i++)
			for (int j = 0; j < n; j++)
				floatP[i*n + j] = (float)P[i][j];
		try {
			pBuffer = device.createBuffer(floatP);
			yBuffer = device.createBuffer(floatY);
			resultBuffer = device.createBuffer(result);
		} catch (RuntimeException e) {
			close();
			throw e;
		}
	}

	@Override
	public void compute(double[] Y, double exaggeration, double[] dY) {
		for (int i = 0; i < floatY.length; i++)
			floatY[i] = (float)Y[i];
		yBuffer.setFromHost(floatY);
		kernel.execute(new long[] {n}, null, n, pBuffer, yBuffer, resultBuffer);
		resultBuffer.getFromDevice(result);

		double total = 0.0;
		for (int i = 0; i < n; i++)
			total += result[5*i + 4];
		for (int i = 0; i < n; i++)
			for (int d = 0; d < 2; d++)
				dY[2*i + d] = Gradient.combine(result[5*i + d], result[5*i + 2 + d], exaggeration, total);
	}

	@Override
	public void close() {
		for (CyCLBuffer buffer: new CyCLBuffer[] {pBuffer, yBuffer, resultBuffer})
			if (buffer != null)
				buffer.free();
		pBuffer = yBuffer = resultBuffer = null;
	}

	/**
	 * Switches to the processors if there's a problem with OpenCL
	 */
	static class WithFallback implements Gradient {
		private Gradient gradient;
		private final Gradient fallback;
		private final TaskMonitor monitor;

		WithFallback(Gradient gradient, Gradient fallback, TaskMonitor monitor) {
			this.gradient = gradient;
			this.fallback = fallback;
			this.monitor = monitor;
		}

		@Override
		public void compute(double[] Y, double exaggeration, double[] dY) {
			if (gradient != fallback) {
				try {
					gradient.compute(Y, exaggeration, dY);
					boolean valid = true;
					for (double value: dY)
						valid &= Double.isFinite(value);
					if (valid) return;
					monitor.showMessage(TaskMonitor.Level.WARN, "OpenCL gave an invalid result, so using the processors instead");
				} catch (RuntimeException e) {
					monitor.showMessage(TaskMonitor.Level.WARN, "OpenCL failed, so using the processors instead: " + e);
				}
				close();
				gradient = fallback;
			}
			fallback.compute(Y, exaggeration, dY);
		}

		@Override
		public void close() {
			gradient.close();
		}
	}
}
