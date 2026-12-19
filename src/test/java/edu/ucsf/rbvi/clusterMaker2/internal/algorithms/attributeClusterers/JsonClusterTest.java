package edu.ucsf.rbvi.clusterMaker2.internal.algorithms.attributeClusterers;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.List;

import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.junit.Test;

public class JsonClusterTest {

	private static String clusters(String... attrList) throws Exception {
		List<String> order = Arrays.asList("a", "b", "c");
		String json = "{"+AbstractAttributeClusterer.jsonCluster(order, Arrays.asList(attrList), null)+"}";
		String result = "";
		for (Object o: (JSONArray)((JSONObject)new JSONParser().parse(json)).get("clusters")) {
			JSONObject cluster = (JSONObject)o;
			result += cluster.get("clusterNumber")+"="+cluster.get("members")+";";
		}
		return result;
	}

	@Test
	public void includesClusterZero() throws Exception {
		assertEquals("0=[\"a\",\"c\"];1=[\"b\"];", clusters("a\t0", "c\t0", "b\t1"));
	}

	@Test
	public void includesLastClusterWhenNumberingStartsAtOne() throws Exception {
		assertEquals("1=[\"a\"];2=[\"b\"];3=[\"c\"];", clusters("a\t1", "b\t2", "c\t3"));
	}

	@Test
	public void handlesASingleCluster() throws Exception {
		assertEquals("0=[\"a\",\"b\",\"c\"];", clusters("a\t0", "b\t0", "c\t0"));
	}
}
