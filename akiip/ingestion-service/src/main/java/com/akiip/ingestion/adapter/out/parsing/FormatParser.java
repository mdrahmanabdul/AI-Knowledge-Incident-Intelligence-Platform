package com.akiip.ingestion.adapter.out.parsing;

import com.akiip.ingestion.application.parsing.ParsedDocument;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/** One file format. {@link DocumentParsers} picks the parser whose MIME types match. */
interface FormatParser {

    Set<String> mimeTypes();

    ParsedDocument parse(InputStream content) throws IOException;

    /** Reads a text file as UTF-8 and drops the byte-order mark some Windows editors add. */
    static String readUtf8(InputStream content) throws IOException {
        String text = new String(content.readAllBytes(), StandardCharsets.UTF_8);
        return text.startsWith("﻿") ? text.substring(1) : text;
    }
}
