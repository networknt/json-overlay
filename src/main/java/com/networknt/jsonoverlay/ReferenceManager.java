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

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.url.URLNormalizer;


public class ReferenceManager {

	private ReferenceRegistry registry;
	private URL docUrl;
	private JsonNode doc = null;
	private Map<JsonPointer, Optional<PositionInfo>> positions = new HashMap<>();

	public ReferenceManager() {
		this((URL) null, (JsonLoader) null);
	}

	public ReferenceManager(URL rootUrl) {
		this(rootUrl, (JsonLoader) null);
	}

	public ReferenceManager(URL rootUrl, JsonLoader loader) {
		this.registry = new ReferenceRegistry(loader);
		this.docUrl = rootUrl != null ? normalize(rootUrl, true) : null;
		if (docUrl != null) {
			registry.registerManager(docUrl, this);
		}
	}

	public ReferenceManager(URL rootUrl, JsonNode preloadedDoc, JsonLoader loader) {
		this(rootUrl, loader);
		this.doc = preloadedDoc;
	}

	private ReferenceManager(URL baseUrl, ReferenceRegistry registry) {
		this.docUrl = baseUrl;
		this.registry = registry;
	}

	public Reference getDocReference() {
		return getReference(docUrl == null ? "#" : docUrl.toString());
	}

	public ReferenceManager getManagerFor(URL url) {
		URL normalized = normalize(url, true);
		ReferenceManager manager = registry.getManager(normalized);
		if (manager == null) {
			manager = new ReferenceManager(normalized, registry);
			registry.registerManager(normalized, manager);
		}
		return manager;
	}

	public Reference getReference(JsonNode refNode) {
		String refString = refNode.get("$ref").asText();
		return getReference(refString);
	}

	public Reference getReference(String refString) {
		try {
			if (docUrl == null && (refString.isEmpty() || refString.startsWith("#"))) {
				// Each in-memory root owns its registry, so the fragment alone identifies the target.
				String raw = refString.isEmpty() ? "" : refString.substring(1);
				return new Reference(refString, decodeFragment(raw), "#" + raw, this);
			}
			URL url = new URL(docUrl, refString);
			String fragment = decodeFragment(url.getRef());
			ReferenceManager manager = getManagerFor(url);
			return new Reference(refString, fragment, normalize(url, false).toString(), manager);
		} catch (URISyntaxException | CharacterCodingException e) {
			return new Reference(refString, new ResolutionException("Invalid URI fragment in " + refString, null, e), null);
		} catch (MalformedURLException e) {
			String message = docUrl == null && !refString.matches("^[a-zA-Z][a-zA-Z0-9+.-]*:.*")
					? "A base URL is required for relative reference " + refString
					: "Invalid reference URL " + refString;
			return new Reference(refString, new ResolutionException(message, null, e), null);
		}
	}

	private static String decodeFragment(String raw) throws URISyntaxException, CharacterCodingException {
		if (raw == null || !raw.contains("%")) {
			return raw;
		}
		// Validate escape syntax without URI.getFragment() replacing malformed UTF-8 with U+FFFD.
		String fragment = new URI("#" + raw).getRawFragment();
		var decoder = StandardCharsets.UTF_8.newDecoder();
		var hex = HexFormat.ofDelimiter("%");
		var decoded = new StringBuilder(fragment.length());
		int offset = 0;
		for (int start = fragment.indexOf('%'); start >= 0; start = fragment.indexOf('%', offset)) {
			decoded.append(fragment, offset, start);
			// RFC 6901 section 6: decode each run of escaped octets once, leaving literal '+' intact.
			offset = start + 3;
			while (offset < fragment.length() && fragment.charAt(offset) == '%') {
				offset += 3;
			}
			byte[] bytes = hex.parseHex(fragment, start + 1, offset);
			decoded.append(decoder.decode(ByteBuffer.wrap(bytes)));
		}
		return decoded.append(fragment, offset, fragment.length()).toString();
	}

	public Optional<PositionInfo> getPositionInfo(JsonPointer pointer) {
		if (docUrl == null) {
			return Optional.empty();
		}
		if (!positions.containsKey(pointer)) {
			positions.put(pointer, registry.getPositionInfo(docUrl.toString(), pointer));
		}
		return positions.get(pointer);
	}

	public JsonNode loadDoc() throws IOException {
		if (doc == null && docUrl != null) {
			doc = registry.loadDoc(docUrl);
		}
		return doc;
	}

	public ReferenceRegistry getRegistry() {
		return registry;
	}

	private static URL normalize(URL url, boolean noFrag) {
		if (url != null) {
			URLNormalizer normalizer = new URLNormalizer(url.toString()) //
					.lowerCaseSchemeHost() //
					.upperCaseEscapeSequence() //
					.decodeUnreservedCharacters() //
					.removeDefaultPort() //
					.encodeNonURICharacters() //
					.removeDotSegments();
			if (noFrag) {
				normalizer = normalizer.removeFragment();
			}
			return normalizer.toURL();
		} else {
			return null;
		}
	}
}
