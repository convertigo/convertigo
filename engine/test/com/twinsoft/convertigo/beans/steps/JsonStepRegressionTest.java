package com.twinsoft.convertigo.beans.steps;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.apache.log4j.Logger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.json.BaserowCellFormat;
import com.twinsoft.convertigo.engine.json.JsonPath;
import com.twinsoft.convertigo.engine.json.JsonRowStream;

public class JsonStepRegressionTest {

	private Context cx;
	private Scriptable scope;
	private Logger originalLogger;

	@Before
	public void startRhino() {
		originalLogger = Engine.logBeans;
		Engine.logBeans = Logger.getLogger(getClass());
		cx = Context.enter();
		cx.setLanguageVersion(Context.VERSION_ES6);
		scope = cx.initStandardObjects();
	}

	@After
	public void stopRhino() {
		Context.exit();
		Engine.logBeans = originalLogger;
	}

	private JsonReadStep reader(String path, String input) {
		ScriptableObject.putProperty(scope, "raw", input);
		JsonReadStep read = new JsonReadStep();
		read.setPath(path);
		read.setJson("raw");
		read.setDefaultValue("'fallback'");
		return read;
	}

	@Test
	public void readKeepsTheFirstValueOfATextThatHoldsSeveral() throws Exception {
		assertEquals(1, reader("$.a", "{\"a\":1}\n{\"a\":2}\n").transform(cx, scope));
		assertEquals(1, reader("$.a", "{\"a\":1} ;").transform(cx, scope));
		assertEquals("first", reader("$", "\"first\" \"second\"").transform(cx, scope));
	}

	@Test
	public void readUsesFallbackForATextThatStopsBeforeTheEndOfItsFirstValue() throws Exception {
		assertEquals("fallback", reader("$[0]", "[1,2").transform(cx, scope));
	}

	@Test
	public void readUsesFallbackForMultipleRootsOnWildcardPath() throws Exception {
		assertEquals("fallback", reader("$[*].v", "[{\"v\":7}] [{\"v\":8}]").transform(cx, scope));
	}

	@Test
	public void readKeepsNullAndAcceptsTrailingWhitespace() throws Exception {
		assertNull(reader("$.v", "{\"v\":null}\n \t").transform(cx, scope));
		assertEquals(8, reader("$.v", "{\"v\":7,\"v\":8}\n").transform(cx, scope));
	}

	@Test
	public void requestableJsonSourceCanReadTheFirstRecord() throws Exception {
		class RawTransactionStep extends TransactionStep {
			RawTransactionStep(String response) {
				nativeResult = response;
			}
		}
		var step = new RawTransactionStep("{\"v\":7}\n{\"v\":8}\n");
		assertEquals(7, step.selectJson(JsonPath.parse("$.v")));
	}

	@Test
	public void jsonToXmlSourceCanReadTheFirstRecord() throws Exception {
		var step = new JsonToXmlStep();
		step.jsonSource = "{\"v\":7}\n{\"v\":8}\n";
		assertEquals(7, step.selectJson(JsonPath.parse("$.v")));
	}

	@Test
	public void formatKeepsOptionsForAnAllNullColumn() throws Exception {
		var format = new JsonFormatCellsStep();
		format.setRows("([{ 'État': null, Other: 'value' }])");
		format.setSchema("([{ name: 'État', type: 'number', number_decimal_places: 2 }, { name: 'Other', type: 'text' }])");
		format.setColumns("['État']");
		format.setValuesOnly("true");
		format.setFieldsVariableName("fields");
		var rows = (List<?>) format.transform(cx, scope);
		assertNull(((Map<?, ?>) ((Map<?, ?>) rows.get(0)).get("État")).get("value"));
		var options = (Map<?, ?>) scope.get("fields", scope);
		assertTrue(options.containsKey("État"));
		assertFalse(options.containsKey("Other"));
	}

	@Test
	public void streamKeepsOptionsForAnAllNullColumn() throws Exception {
		List<Object> schema = List.of(Map.of("name", "État", "type", "number"));
		List<Object> rows = List.of(Collections.singletonMap("État", null));
		var formatter = new BaserowCellFormat("UTC", cx, scope);
		var stream = new JsonRowStream(formatter, schema, null, null, true,
				null, null, null, null, 1, rows, "1", null, null, null, null, null);
		var output = new StringBuilder();
		stream.writeArray(output, buffer -> {});
		assertTrue(output.toString().contains("\"value\":null"));
		assertTrue(stream.getLeanFields().containsKey("État"));
	}

	@Test
	public void groupClearsAFormerErrorWhenGroupingIsSkipped() throws Exception {
		var group = new JsonGroupStep();
		group.setRows("([{ 'Ville': 'Été' }])");
		group.setGroupColumns("['Ville']");
		group.setSchema("([{ name: 'Ville', type: 'text' }])");
		group.setAggregations("([{ type: 'sum', column: 'Ville', key: 'total' }])");
		group.setErrorVariableName("error");
		assertEquals(List.of(), group.transform(cx, scope));
		assertNotNull(scope.get("error", scope));

		group.setGroupColumns("null");
		assertEquals(1, ((List<?>) group.transform(cx, scope)).size());
		assertNull(scope.get("error", scope));

		group.setGroupColumns("['Ville']");
		group.transform(cx, scope);
		assertNotNull(scope.get("error", scope));
		group.setRows("null");
		assertNull(group.transform(cx, scope));
		assertNull(scope.get("error", scope));
	}
}
