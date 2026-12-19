package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.dimensionalityReduction.tSNEWrapper;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.cytoscape.cycl.CyCLFactory;
import org.cytoscape.service.util.CyServiceRegistrar;
import org.cytoscape.work.TaskMonitor;
import org.junit.Test;

import com.jujutsu.tsne.Gradient;

public class OpenCLGradientTest {
	private final TaskMonitor monitor = mock(TaskMonitor.class);
	private final Gradient processors = (Y, exaggeration, dY) -> dY[0] = 7;

	@Test
	public void testProgramIsIncluded() {
		assertNotNull(OpenCLGradient.class.getResource("tSNE.cl"));
	}

	@Test
	public void testNotAvailable() {
		double[][] P = new double[OpenCLGradient.MIN_POINTS][OpenCLGradient.MIN_POINTS];
		double[] gradient = new double[2*P.length];
		CyServiceRegistrar registrar = mock(CyServiceRegistrar.class);
		OpenCLGradient.getFactory(registrar, monitor).create(P, 2).compute(new double[2*P.length], 1, gradient);

		when(registrar.getService(any())).thenReturn(mock(CyCLFactory.class));
		OpenCLGradient.getFactory(registrar, monitor).create(P, 2).compute(new double[2*P.length], 1, gradient);

		when(registrar.getService(any())).thenThrow(new RuntimeException("No service"));
		OpenCLGradient.getFactory(registrar, monitor).create(P, 2).compute(new double[2*P.length], 1, gradient);
	}

	@Test
	public void testFallback() {
		double[] gradient = new double[1];
		new OpenCLGradient.WithFallback((Y, exaggeration, dY) -> { throw new RuntimeException("Out of memory"); },
		                                processors, monitor).compute(null, 1, gradient);
		assertArrayEquals(new double[] {7}, gradient, 0);

		new OpenCLGradient.WithFallback((Y, exaggeration, dY) -> dY[0] = Double.NaN, 
		                                processors, monitor).compute(null, 1, gradient);
		assertArrayEquals(new double[] {7}, gradient, 0);

		new OpenCLGradient.WithFallback((Y, exaggeration, dY) -> dY[0] = 3, 
		                                processors, monitor).compute(null, 1, gradient);
		assertArrayEquals(new double[] {3}, gradient, 0);
	}
}
