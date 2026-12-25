package com.example.backend.utils;

import com.example.backend.model.User;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JwtUtilsTest {

    private static final UUID USER_ID = UUID.fromString("6f1c2f0e-4a1b-4c7e-9d52-0d6a3b8c1e77");
    private static final String EMAIL = "ana.pop+test@example.com";
    private static final long ONE_HOUR = 3_600_000;

    /** Issued by generateToken on jjwt 0.11.5 with jjwt-jackson, for this user and this dummy secret. Expires in 2126. */
    private static final String TOKEN_FROM_JJWT_0_11_5 = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJhbmEucG9wK3Rlc3RAZXhhbXBsZS5jb20iLCJpZCI6IjZmMWMyZjBlLTRhMWItNGM3ZS05ZDUyLTBkNmEzYjhjMWU3NyIsImlhdCI6MTc5ODIxMDE4MiwiZXhwIjo0OTUxODEwMTgyfQ.QkNZv5_6YSABlpyM-Pd-Q1a84uTqmoKLYeiVKdIlOFw";

    private JwtUtils jwtUtils;
    private User user;

    @BeforeEach
    void setup() {
        jwtUtils = new JwtUtils();
        ReflectionTestUtils.setField(jwtUtils, "secret", "dummy-secret-used-only-by-the-tests");
        ReflectionTestUtils.setField(jwtUtils, "expiration", ONE_HOUR);
        jwtUtils.init();

        user = new User("Ana", "Pop", EMAIL, "hash");
        ReflectionTestUtils.setField(user, "id", USER_ID);
    }

    @Test
    void generateToken_ReadBack_KeepsTheClaims() {
        assertTokenIsAccepted(jwtUtils.generateToken(user));
    }

    @Test
    void validateToken_IssuedByJjwt0115_IsStillAccepted() {
        assertTokenIsAccepted(TOKEN_FROM_JJWT_0_11_5);
    }

    /**
     * The payload is not valid compressed data, so a parser that decompresses it before checking the signature
     * fails with a CompressionException instead. jjwt 0.11.5 did, which let anyone make the server inflate data.
     */
    @Test
    void extractEmail_ForgedTokenWithZipHeader_IsRejectedBeforeDecompressing() {
        String forged = base64Url("{\"alg\":\"HS256\",\"zip\":\"DEF\"}")
                + "." + base64Url("{\"sub\":\"" + EMAIL + "\"}")
                + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);

        assertThrows(SignatureException.class, () -> jwtUtils.extractEmail(forged));
    }

    /** jjwt 0.13.0 can still be made to inflate encrypted tokens, but only by an app that gives it a decryption key. */
    @Test
    void extractEmail_EncryptedTokenWithZipHeader_IsRejected() {
        String encrypted = base64Url("{\"alg\":\"dir\",\"enc\":\"A256GCM\",\"zip\":\"DEF\"}")
                + ".." + base64Url("iv-12-bytes!") + "." + base64Url("payload") + "." + base64Url("sixteen-byte-tag");

        assertThrows(UnsupportedJwtException.class, () -> jwtUtils.extractEmail(encrypted));
    }

    private void assertTokenIsAccepted(String token) {
        assertEquals(EMAIL, jwtUtils.extractEmail(token));
        assertEquals(USER_ID, jwtUtils.extractUserId(token));
        assertTrue(jwtUtils.validateToken(token, user));
    }

    private static String base64Url(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
