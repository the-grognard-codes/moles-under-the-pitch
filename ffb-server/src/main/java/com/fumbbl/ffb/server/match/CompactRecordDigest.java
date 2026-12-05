package com.fumbbl.ffb.server.match;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** SHA-256 of the previous 32 digest bytes followed by the canonical UTF-8 record bytes. */
final class CompactRecordDigest {
    static final String SEED = "0".repeat(64);

    String advance(String prior, byte[] record) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(HexFormat.of().parseHex(prior));
            return HexFormat.of().formatHex(digest.digest(record));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
