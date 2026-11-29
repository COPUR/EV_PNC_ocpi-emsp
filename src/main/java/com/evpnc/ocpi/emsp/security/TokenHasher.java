package com.evpnc.ocpi.emsp.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * Cryptographic token hashing and OCPI Base64-or-raw token decoding utilities.
 */
public final class TokenHasher {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private TokenHasher() {
    }

    public static String sha256Hex(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    public static String generateToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Computes candidate SHA-256 hashes from an OCPI Authorization header token value,
     * supporting both Base64-encoded UTF-8 tokens (OCPI 2.2.1) and raw tokens.
     */
    public static List<String> candidateHashes(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return List.of();
        }
        String trimmed = headerValue.trim();
        List<String> hashes = new ArrayList<>(2);
        hashes.add(sha256Hex(trimmed));
        try {
            byte[] decodedBytes = Base64.getDecoder().decode(trimmed);
            String decoded = new String(decodedBytes, StandardCharsets.UTF_8);
            if (!decoded.isBlank() && isPrintableAscii(decoded) && !decoded.equals(trimmed)) {
                hashes.add(sha256Hex(decoded));
            }
        } catch (IllegalArgumentException ignored) {
            // Not Base64; raw token hash already added.
        }
        return List.copyOf(hashes);
    }

    private static boolean isPrintableAscii(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch < 0x20 || ch > 0x7E) {
                return false;
            }
        }
        return true;
    }
}
