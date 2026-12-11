package com.fumbbl.ffb.server.match;

import com.eclipsesource.json.JsonObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class CanonicalJsonTest {
	@Test void chunkedFingerprintPreservesUtf8WhenASurrogatePairCrossesAChunkBoundary() throws Exception {
		String json = "x".repeat(8191) + "🦔 café “Unicode”";
		assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8)),
			new JsonDigest().sha256Bytes(json));
	}

	@Test void canonicalWriterRetainsTheExistingSortedChecksumEncodingAndUtf8Limit() {
		JsonObject unordered = new JsonObject().add("z", new JsonObject().add("b", "café 🦔").add("a", 1)).add("a", true);
		JsonObject ordered = new JsonObject().add("a", true).add("z", new JsonObject().add("a", 1).add("b", "café 🦔"));
		String expected = ordered.toString();
		long bytes = new Utf8Size().bytes(expected);
		assertEquals(expected, new CanonicalJson().encode(unordered, bytes));
		assertThrows(MatchService.Failure.class, () -> new CanonicalJson().encode(unordered, bytes - 1));
	}
}
