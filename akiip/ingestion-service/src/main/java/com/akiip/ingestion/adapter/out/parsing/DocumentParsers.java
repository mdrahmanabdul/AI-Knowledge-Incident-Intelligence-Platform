package com.akiip.ingestion.adapter.out.parsing;

import com.akiip.ingestion.application.parsing.ParsedDocument;
import com.akiip.ingestion.application.parsing.UnparseableDocumentException;
import com.akiip.ingestion.application.port.out.DocumentParserPort;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Picks the right {@link FormatParser} for a MIME type. Spring injects every parser bean. */
@Component
public class DocumentParsers implements DocumentParserPort {

    private final Map<String, FormatParser> byMimeType = new HashMap<>();

    DocumentParsers(List<FormatParser> parsers) {
        for (FormatParser parser : parsers) {
            for (String mimeType : parser.mimeTypes()) {
                byMimeType.put(mimeType, parser);
            }
        }
    }

    @Override
    public ParsedDocument parse(String mimeType, InputStream content) throws IOException {
        FormatParser parser = byMimeType.get(mimeType);
        if (parser == null) {
            throw new UnparseableDocumentException("No parser for MIME type '" + mimeType + "'");
        }
        return parser.parse(content);
    }
}
