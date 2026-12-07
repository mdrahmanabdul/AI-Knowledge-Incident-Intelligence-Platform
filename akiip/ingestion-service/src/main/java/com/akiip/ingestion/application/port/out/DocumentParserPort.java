package com.akiip.ingestion.application.port.out;

import com.akiip.ingestion.application.parsing.ParsedDocument;

import java.io.IOException;
import java.io.InputStream;

/** Extracts heading sections from a file. Implemented with PDFBox, Apache POI, flexmark and jsoup. */
public interface DocumentParserPort {

    /**
     * @param mimeType the type decided at upload time (e.g. application/pdf, text/markdown)
     * @throws IOException if the content can't be read or is not a valid file of that type
     * @throws com.akiip.ingestion.application.parsing.UnparseableDocumentException if no parser fits
     */
    ParsedDocument parse(String mimeType, InputStream content) throws IOException;
}
