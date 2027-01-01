/*********************************************************************
 *  Copyright (c) 2017 ModelSolv, Inc. and others.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 *  Contributors:
 *     ModelSolv, Inc.
 *     - initial API and implementation and/or initial documentation
 **********************************************************************/
package com.networknt.jsonoverlay;

import java.net.URI;
import java.net.URL;
import java.util.*;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.Iterators;
import com.google.common.collect.Maps;
import com.google.common.collect.Queues;
import com.google.common.collect.Sets;

public class PropertiesTests {

	private static JsonNodeFactory jfac = JsonNodeFactory.instance;
	private ReferenceManager refMgr = new ReferenceManager();
	private final Object LIST = new Object();
	private final Object MAP = new Object();
	private final Object ROOT_MAP = new Object();
	private final Object END = new Object();

	@Test
	public void generatedExtensionReferencesRoundTrip() throws Exception {
		var loader = new JsonLoader();
		var tree = loader.loadString(null, """
				x-note: 1
				map: {'': 2}
				components:
				  schemas:
				    Pet: {x-note: 3}
				""");
		for (URL base : new URL[] { null, URI.create("https://example.invalid/spec.yaml").toURL() }) {
			var manager = new ReferenceManager(base, tree, loader);
			String prefix = base == null ? "#" : base + "#";
			for (String path : List.of("", "/components/schemas/Pet")) {
				var ref = path.isEmpty() ? manager.getDocReference() : manager.getReference("#" + path);
				var overlay = Foo.factory.create(ref.getJson(), null, manager);
				overlay._setCreatingRef(ref);
				Foo foo = Overlay.of(overlay).get();
				var note = Overlay.of(foo.getRootMap(), "x-note");
				Assertions.assertEquals(path + "/x-note", note.getPathFromRoot());
				String extension = note.getJsonReference();
				Assertions.assertEquals(prefix + path + "/x-note", extension);
				Assertions.assertSame(tree.at(path + "/x-note"), manager.getReference(extension).getJson());
				if (path.isEmpty()) {
					var entry = Overlay.of(foo.getMapField(), "");
					Assertions.assertEquals("/map/", entry.getPathFromRoot());
					String emptyKey = entry.getJsonReference();
					Assertions.assertEquals(prefix + "/map/", emptyKey);
					Assertions.assertSame(tree.at("/map/"), manager.getReference(emptyKey).getJson());
				}
			}
		}
	}

	@Test
	public void emptyMapKeyHasItsOwnSourcePosition() throws Exception {
		var loader = new JsonLoader();
		URL base = URI.create("https://example.invalid/spec.yaml").toURL();
		var tree = loader.loadString(base, """
				map:
				  other: 1
				  '': 2
				""");
		var manager = new ReferenceManager(base, tree, loader);
		var root = Foo.factory.create(tree, null, manager);
		root._setCreatingRef(manager.getDocReference());
		Foo foo = Overlay.of(root).get();
		var entry = Overlay.of(foo.getMapField(), "");
		var position = entry.getPositionInfo().orElseThrow();
		Assertions.assertEquals("/map/", position.getPointer().toString());
		Assertions.assertEquals(base.toString(), position.getDocumentUrl());
		Assertions.assertEquals(3, position.getLine());
	}

	@Test
	public void testScalars() {
		Foo foo = createFooWithJson("hello");
		Assertions.assertEquals("hello", foo.getStringField());
		Assertions.assertNull(foo.getNumField());
		foo.setStringField("bye");
		Assertions.assertEquals("bye", foo.getStringField());
		foo.setNumField(10);
		Assertions.assertEquals(Integer.valueOf(10), foo.getNumField());
		foo.setStringField(null);
		Assertions.assertNull(foo.getStringField());
		Assertions.assertTrue(foo == foo._getRoot());
		JsonOverlay<String> stringOverlay = foo._getOverlay("stringField", String.class);
		Assertions.assertTrue(foo == stringOverlay._getRoot());
		Assertions.assertNull(Overlay.of(foo).getModel());
	}

	@Test
	public void testList() {
		Foo foo = createFooWithJson("hello", LIST, 1, 2, 3, END, 10);
		Assertions.assertEquals(Arrays.asList(1, 2, 3), foo.getListField());
		checkPropertyNames(foo, "string", "list", "num");
	}

	@Test
	public void testMap() {
		Foo foo = createFooWithJson("hello", MAP, "a", 1, "b", 1, END, 10);
		Assertions.assertEquals(Maps.toMap(Arrays.asList("a", "b"), s -> 1), foo.getMapField());
		checkPropertyNames(foo, "string", "map", "num");
	}

	@Test
	public void testRootMap() {
		Foo foo = createFooWithJson("hello", ROOT_MAP, "x-a", 1, "x-b", 1, END, 10);
		Assertions.assertEquals(Maps.toMap(Arrays.asList("x-a", "x-b"), s -> 1), foo.getRootMap());
	}

	@Test
	public void testMixture() {
		Foo foo = createFooWithJson(10, LIST, 10, 20, 30, END, ROOT_MAP, "x-a", 1, END, "hello", MAP, "a", 1, "b", 1,
				END);
		Assertions.assertEquals(Integer.valueOf(10), foo.getNumField());
		Assertions.assertEquals("hello", foo.getStringField());
		Assertions.assertEquals(Arrays.asList(10, 20, 30), foo.getListField());
		Assertions.assertEquals(Maps.toMap(Arrays.asList("a", "b"), s -> 1), foo.getMapField());
		Assertions.assertEquals(Maps.toMap(Arrays.asList("x-a"), s -> 1), foo.getRootMap());
		checkPropertyNames(foo, "num", "list", "string", "map", "x-a");
		Foo copy = (Foo) foo._copy();
		Assertions.assertFalse(foo == copy, "Copy operation should create different object");
		Assertions.assertEquals(foo, copy);
		for (String name : foo._getPropertyNames()) {
			Assertions.assertFalse(foo._getOverlay(name) == copy._getOverlay(name), "Copy operation should create copy of each property value");
		}
		// foo2 has same content as foo, but numField comes last instead of
		// first
		Foo foo2 = createFooWithJson(LIST, 10, 20, 30, END, 10, ROOT_MAP, "x-a", 1, END, "hello", MAP, "a", 1, "b", 1,
				END);
		Assertions.assertEquals(foo, foo2);
		Assertions.assertFalse(foo.equals(foo2, true), "Property order difference not detected");
	}

	@Test
	public void testSerializationOrder() {
		Foo foo = createFooWithJson("hello", 1);
		checkPropertyNames(foo, "string", "num");
		foo = createFooWithJson(1, "hello");
		checkPropertyNames(foo, "num", "string");
		foo = createFooWithJson("hello");
		checkPropertyNames(foo, "string");
		foo.setNumField(10);
		checkPropertyNames(foo, "string", "num");
		foo = createFooWithJson(1);
		checkPropertyNames(foo, "num");
		foo.setStringField("hello");
		checkPropertyNames(foo, "num", "string");
		foo = createFooWithJson();
		checkPropertyNames(foo);
	}

	@Test
	public void testPropertyNames() {
		Foo foo = createFooWithJson();
		Assertions.assertEquals(new HashSet<>(Arrays.asList("stringField", "numField", "listField", "mapField", "rootMap")),
				Sets.newHashSet(Overlay.of(foo).getPropertyNames()));
	}

	private void checkPropertyNames(Foo foo, String... expected) {
		Assertions.assertArrayEquals(expected, Iterators.toArray(foo._toJson().fieldNames(), String.class));
	}

	private Foo createFooWithJson(Object... values) {
		Deque<Object> queue = Queues.newArrayDeque(Arrays.asList(values));
		ObjectNode json = jfac.objectNode();
		while (!queue.isEmpty()) {
			Object value = queue.removeFirst();
			if (value instanceof String) {
				json.put("string", (String) value);
			} else if (value instanceof Integer) {
				json.put("num", (Integer) value);
			} else if (value == LIST) {
				json.set("list", gatherList(queue));
			} else if (value == MAP) {
				json.set("map", gatherMap(queue));
			} else if (value == ROOT_MAP) {
				json.setAll(gatherMap(queue));
			}
		}
		return (Foo) Foo.factory.create(json, null, refMgr);
	}

	private ArrayNode gatherList(Deque<Object> queue) {
		ArrayNode array = jfac.arrayNode();
		while (!queue.isEmpty()) {
			Object value = queue.removeFirst();
			if (value == END) {
				break;
			}
			array.add((Integer) value);
		}
		return array;
	}

	private ObjectNode gatherMap(Deque<Object> queue) {
		ObjectNode map = jfac.objectNode();
		while (!queue.isEmpty()) {
			Object key = queue.removeFirst();
			if (key == END) {
				break;
			}
			Integer value = (Integer) queue.removeFirst();
			map.put((String) key, value);
		}
		return map;
	}

	public static class Foo extends PropertiesOverlay<Foo> {

		private Foo(JsonNode json, JsonOverlay<?> parent, ReferenceManager refMgr) {
			super(json, parent, factory, refMgr);
		}

		private Foo(Foo value, JsonOverlay<?> parent, ReferenceManager refMgr) {
			super(value, parent, factory, refMgr);
		}

		@Override
		protected void _elaborateJson() {
			_createScalar("stringField", "string", StringOverlay.factory);
			_createScalar("numField", "num", IntegerOverlay.factory);
			_createList("listField", "list", IntegerOverlay.factory);
			_createMap("mapField", "map", IntegerOverlay.factory, null);
			_createMap("rootMap", "", IntegerOverlay.factory, "x-.*");
		}

		public String getStringField() {
			return _get("stringField", String.class);
		}

		public void setStringField(String value) {
			_setScalar("stringField", value, String.class);
		}

		public Integer getNumField() {
			return _get("numField", Integer.class);
		}

		public void setNumField(Integer value) {
			_setScalar("numField", value, Integer.class);
		}

		public List<Integer> getListField() {
			return _getList("listField", Integer.class);
		}

		public Map<String, Integer> getMapField() {
			return _getMap("mapField", Integer.class);
		}

		public Map<String, Integer> getRootMap() {
			return _getMap("rootMap", Integer.class);
		}

		public static OverlayFactory<Foo> factory = new OverlayFactory<Foo>() {

			@Override
			protected Class<? extends JsonOverlay<? super Foo>> getOverlayClass() {
				return Foo.class;
			}

			@Override
			protected JsonOverlay<Foo> _create(Foo value, JsonOverlay<?> parent, ReferenceManager refMgr) {
				return new Foo(value, parent, refMgr);
			}

			@Override
			protected JsonOverlay<Foo> _create(JsonNode json, JsonOverlay<?> parent, ReferenceManager refMgr) {
				return new Foo(json, parent, refMgr);
			}

		};

		@Override
		protected OverlayFactory<Foo> _getFactory() {
			return factory;
		}
	}
}
