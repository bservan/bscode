package dev.bscode.requests;

/** A request header as the user wrote it; an unchecked one is kept but not sent. */
public record Header(String name, String value, boolean enabled) {
    public Header {
        name = name == null ? "" : name;
        value = value == null ? "" : value;
    }
}
