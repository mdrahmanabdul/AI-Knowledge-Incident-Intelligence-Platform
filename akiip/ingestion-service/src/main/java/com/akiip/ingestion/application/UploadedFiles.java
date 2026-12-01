package com.akiip.ingestion.application;

import com.akiip.ingestion.application.UploadRejectedException.Reason;
import com.akiip.ingestion.application.port.ContentSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Small helpers for uploaded files: safe names and SHA-256 fingerprints. */
final class UploadedFiles {

    static final int MAX_NAME_LENGTH = 255;

    private UploadedFiles() {
    }

    /**
     * Keeps only the last path segment ("C:\\docs\\runbook.pdf" -> "runbook.pdf"; some browsers
     * send full paths) and rejects blank, over-long or control-character names.
     */
    static String safeName(String originalFilename) {
        String name = originalFilename == null ? "" : originalFilename.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).strip();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            throw new UploadRejectedException(Reason.INVALID_NAME, "The uploaded file has no name.");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new UploadRejectedException(Reason.INVALID_NAME,
                    "The file name is longer than " + MAX_NAME_LENGTH + " characters.");
        }
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw new UploadRejectedException(Reason.INVALID_NAME, "The file name contains control characters.");
        }
        return name;
    }

    /** "runbook.v2.pdf" -> "runbook.v2" */
    static String withoutExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(0, dot) : filename;
    }

    /**
     * SHA-256 of the content as 64 lowercase hex characters. Streams the file in 64 KB
     * blocks, so a 50 MB upload never has to fit in memory.
     */
    static String sha256Hex(ContentSource content) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime ships SHA-256", e);
        }
        byte[] buffer = new byte[64 * 1024];
        try (InputStream in = content.openStream()) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the uploaded file", e);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
