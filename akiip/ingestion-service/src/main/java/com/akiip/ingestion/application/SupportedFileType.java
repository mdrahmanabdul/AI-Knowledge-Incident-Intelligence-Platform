package com.akiip.ingestion.application;

import com.akiip.ingestion.application.UploadRejectedException.Reason;

import java.util.List;
import java.util.Locale;

/**
 * File types the parser (Day 6+) will understand. We decide by extension and set the
 * MIME type ourselves instead of trusting the Content-Type the browser sends.
 */
public enum SupportedFileType {

    PDF("application/pdf", "pdf"),
    DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx"),
    MARKDOWN("text/markdown", "md", "markdown"),
    TEXT("text/plain", "txt", "log"),
    HTML("text/html", "html", "htm"),
    JSON("application/json", "json"),
    YAML("application/yaml", "yaml", "yml");

    private final String mimeType;
    private final List<String> extensions;

    SupportedFileType(String mimeType, String... extensions) {
        this.mimeType = mimeType;
        this.extensions = List.of(extensions);
    }

    public String mimeType() {
        return mimeType;
    }

    public static SupportedFileType fromFilename(String filename) {
        int dot = filename.lastIndexOf('.');
        String extension = dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        for (SupportedFileType type : values()) {
            if (type.extensions.contains(extension)) {
                return type;
            }
        }
        throw new UploadRejectedException(Reason.UNSUPPORTED_TYPE,
                "Files of type '." + extension + "' are not supported. Supported: " + allExtensions() + ".");
    }

    private static String allExtensions() {
        StringBuilder all = new StringBuilder();
        for (SupportedFileType type : values()) {
            for (String extension : type.extensions) {
                all.append(all.isEmpty() ? "" : ", ").append('.').append(extension);
            }
        }
        return all.toString();
    }
}
