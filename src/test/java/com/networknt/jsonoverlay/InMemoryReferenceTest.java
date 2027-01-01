package com.networknt.jsonoverlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.core.JsonPointer;

class InMemoryReferenceTest {
	private final JsonLoader loader = new JsonLoader();

	private ReferenceManager document(String yaml) throws IOException {
		return new ReferenceManager(null, loader.loadString(null, yaml), loader);
	}

	@Test
	void missingDocumentIsAnInvalidReference() {
		var ref = new ReferenceManager().getDocReference();
		assertTrue(ref.isInvalid());
		assertEquals("Referenced document is empty", ref.getInvalidReason().getMessage());
	}

	@Test
	void rootAndFragmentsStayWithinTheirDocument() throws IOException {
		var first = document("value: first\nalias: {$ref: '#/value'}");
		var second = document("value: second");
		assertSame(first.loadDoc(), first.getDocReference().getJson());
		assertSame(first.loadDoc(), first.getReference("#").getJson());
		assertEquals("#", first.getReference("").getNormalizedRef());
		assertTrue(first.getPositionInfo(JsonPointer.compile("/value")).isEmpty());
		assertEquals("first", first.getReference("#/alias").getJson().asText());
		assertEquals("second", second.getReference("#/value").getJson().asText());
		assertTrue(first.getReference("#/missing").isInvalid());
	}

	@Test
	void generatedReferencesRoundTripLiteralPropertyNames() throws IOException {
		var memory = document("""
				'first name': space
				'first%20name': percent
				'components/a~b': pointer
				'café+#%': punctuation
				""");
		var url = URI.create("https://example.invalid/spec.yaml").toURL();
		var based = new ReferenceManager(url, memory.loadDoc(), loader);
		for (var manager : new ReferenceManager[] { memory, based }) {
			var root = MapOverlay.getFactory(StringOverlay.factory, null).create(manager.loadDoc(), null, manager);
			root._setCreatingRef(manager.getDocReference());
			var properties = Overlay.of(root).get();
			for (String key : properties.keySet()) {
				String ref = Overlay.of(properties, key).getJsonReference();
				assertSame(manager.loadDoc().get(key), manager.getReference(ref).getJson(), ref);
			}
			String prefix = manager == memory ? "#" : url + "#";
			assertEquals(prefix + "/first%20name", Overlay.of(properties, "first name").getJsonReference());
			assertEquals(prefix + "/first%2520name", Overlay.of(properties, "first%20name").getJsonReference());

			Overlay.getMapOverlay(Overlay.of(root)).set("added%20key", "added");
			assertEquals(prefix + "/added%2520key", Overlay.of(properties, "added%20key").getJsonReference());
		}
	}

	@Test
	void decodesFragmentsOnceBeforeCompilingPointers() throws IOException {
		var memory = document("""
				'first name': space
				'first%20name': percent
				'first+name': plus
				'café/a': unicode
				'\uFFFD': replacement
				""");
		var url = URI.create("https://example.invalid/spec.yaml").toURL();
		var based = new ReferenceManager(url, memory.loadDoc(), loader);
		for (var manager : new ReferenceManager[] { memory, based }) {
			assertEquals("space", manager.getReference("#/first%20name").getJson().asText());
			assertEquals("percent", manager.getReference("#/first%2520name").getJson().asText());
			assertEquals("plus", manager.getReference("#/first+name").getJson().asText());
			assertEquals("plus", manager.getReference("#/first%2Bname").getJson().asText());
			assertEquals("unicode", manager.getReference("#/caf%C3%A9%7E1a").getJson().asText());
			assertEquals("replacement", manager.getReference("#/%EF%BF%BD").getJson().asText());
			for (String invalid : new String[] { "#/bad%2", "#/%FF", "#/%C3", "#/%C0%AF", "#/%ED%A0%80" }) {
				var ref = manager.getReference(invalid);
				assertTrue(ref.isInvalid(), invalid);
				assertTrue(ref.getInvalidReason().getMessage().contains("Invalid URI fragment"));
			}
		}
	}

	@Test
	void detectsLocalCycle() throws IOException {
		var manager = document("a: {$ref: '#/b'}\nb: {$ref: '#/a'}");
		var ref = manager.getReference("#/a");
		assertTrue(ref.isInvalid());
		assertInstanceOf(ResolutionException.ReferenceCycleException.class, ref.getInvalidReason());
	}

	@Test
	void fragmentsFollowTheReferencedDocument(@TempDir Path dir) throws IOException {
		var file = Files.writeString(dir.resolve("common.yaml"), "alias: {$ref: '#/value'}\nvalue: external");
		var manager = document("value: local\nalias: {$ref: '" + file.toUri() + "#/alias'}");
		var alias = manager.getReference("#/alias");
		assertEquals("external", alias.getJson().asText());
		assertSame(manager.getManagerFor(file.toUri().toURL()), alias.getManager());
		assertEquals("#/alias", alias.getNormalizedRef());
		assertEquals("/alias", alias.getFragment());
		assertEquals("/value", alias.getTarget().getFragment());
		assertEquals(file.toUri().toURL() + "#/value", alias.getTarget().getNormalizedRef());
	}

	@Test
	void relativeFileRequiresBaseEvenInChain(@TempDir Path dir) throws IOException {
		var file = Files.writeString(dir.resolve("common.yaml"), "value: external");
		String relative = "./common.yaml#/value";
		var manager = document("alias: {$ref: '" + relative + "'}");
		for (String name : new String[] { relative, "#/alias" }) {
			var ref = manager.getReference(name);
			assertTrue(ref.isInvalid());
			assertTrue(ref.getInvalidReason().getMessage().contains("base URL"));
			assertFalse(ref.resolve());
		}
		assertEquals("external", manager.getReference(file.toUri() + "#/value").getJson().asText());
		var based = new ReferenceManager(dir.resolve("root.yaml").toUri().toURL(), manager.loadDoc(), loader);
		assertEquals("external", based.getReference("#/alias").getJson().asText());
	}
}
