package dev.bscode.forge;

import java.net.URI;
import java.util.Objects;

/**
 * @param head        the commit it points to (full id); null when unknown
 * @param isDefault   the repository's default branch
 * @param isProtected pushing to it is restricted
 */
public record Branch(String name, String head, boolean isDefault, boolean isProtected, URI webUri) {

    public Branch {
        Objects.requireNonNull(name, "name");
    }

    /** The first 7 characters of {@link #head}, or "". */
    public String shortHead() {
        return head == null ? "" : head.substring(0, Math.min(7, head.length()));
    }
}
