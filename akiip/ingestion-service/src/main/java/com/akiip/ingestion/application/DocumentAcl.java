package com.akiip.ingestion.application;

import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Rules for document.allowed_groups (Day 17): Keycloak group names, at most 20 per document.
 * Empty = everyone in the tenant may read the document.
 */
public final class DocumentAcl {

    static final int MAX_GROUPS = 20;
    private static final Pattern GROUP = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    private DocumentAcl() {
    }

    /** Trimmed, de-duplicated, validated group names. */
    public static Set<String> validated(Collection<String> groups) {
        Set<String> clean = new TreeSet<>();
        for (String group : groups) {
            if (group == null || group.isBlank()) {
                continue;
            }
            String name = group.strip();
            if (!GROUP.matcher(name).matches()) {
                throw new UploadRejectedException(UploadRejectedException.Reason.INVALID_REQUEST,
                        "Invalid group name '" + name + "': use letters, digits, '.', '_' or '-' (max 64).");
            }
            clean.add(name);
        }
        if (clean.size() > MAX_GROUPS) {
            throw new UploadRejectedException(UploadRejectedException.Reason.INVALID_REQUEST,
                    "At most " + MAX_GROUPS + " groups can be allowed on one document.");
        }
        return Set.copyOf(clean);
    }
}
