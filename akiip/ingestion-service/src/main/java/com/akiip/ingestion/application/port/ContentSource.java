package com.akiip.ingestion.application.port;

import java.io.IOException;
import java.io.InputStream;

/**
 * Something we can read the uploaded bytes from, as many times as needed.
 * The upload reads the file twice: once to compute the SHA-256, once to send it to object storage.
 * (A MultipartFile satisfies this with {@code file::getInputStream}.)
 */
@FunctionalInterface
public interface ContentSource {

    InputStream openStream() throws IOException;
}
