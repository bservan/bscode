package dev.bscode.git;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where a repository is hosted: the server and the repository's path there, e.g. {@code github.com} and
 * {@code octo/hello}, or {@code gitlab.example.com} and {@code group/subgroup/app}.
 *
 * @param host lower case, without user or port
 * @param path the repository's path, without leading or trailing slashes or {@code .git}
 */
public record RepositoryRef(String host, String path) {

    /** {@code user@host:path}, git's short form of an SSH URL. */
    private static final Pattern SCP_LIKE = Pattern.compile("^(?:[^@/]+@)?([^:/]+):(?!//)(.+)$");

    public RepositoryRef {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(path, "path");
        if (host.isBlank() || path.isBlank()) {
            throw new IllegalArgumentException("host and path must not be blank");
        }
    }

    /** The repository's name: the last part of its path. */
    public String name() {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** Its owner (user, organization or group, with subgroups); empty for a path of one part. */
    public String owner() {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    /** Its page on the server, assuming the server's web pages use https on the default port. */
    public URI webUri() {
        return URI.create("https://" + host + "/" + path);
    }

    /**
     * Where a remote URL points: https, http, ssh, git and {@code user@host:path} URLs. Empty for local
     * paths, {@code file:} URLs and URLs without a path.
     */
    public static Optional<RepositoryRef> parse(String url) {
        if (url == null || url.isBlank()) {
            return Optional.empty();
        }
        String u = url.strip();
        String host;
        String path;
        if (u.contains("://")) {
            URI uri;
            try {
                uri = new URI(u);
            } catch (URISyntaxException e) {
                return Optional.empty();
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("https") && !scheme.equals("http") && !scheme.equals("ssh") && !scheme.equals("git")
                    && !scheme.equals("git+ssh") && !scheme.equals("ssh+git")) {
                return Optional.empty();
            }
            host = uri.getHost();
            path = uri.getPath();
        } else {
            if (u.startsWith("/") || u.startsWith(".") || u.matches("^[A-Za-z]:[\\\\/].*")) {
                return Optional.empty(); // a local path (also C:\...)
            }
            Matcher m = SCP_LIKE.matcher(u);
            if (!m.matches()) {
                return Optional.empty();
            }
            host = m.group(1);
            path = m.group(2);
        }
        if (host == null || host.isBlank() || path == null) {
            return Optional.empty();
        }
        path = path.replaceAll("^/+|/+$", "");
        if (path.endsWith(".git")) {
            path = path.substring(0, path.length() - 4);
        }
        path = path.replaceAll("/+$", "");
        if (path.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new RepositoryRef(host.toLowerCase(Locale.ROOT), path));
    }

    /**
     * The URL without a user name or password in it ({@code https://user:token@host/...} has been
     * seen in real configurations). The user of an SSH URL ({@code git@...}) is not a secret and stays.
     */
    public static String withoutCredentials(String url) {
        if (url == null) {
            return null;
        }
        int scheme = url.indexOf("://");
        if (scheme < 0) {
            return url;
        }
        String prefix = url.substring(0, scheme).toLowerCase(Locale.ROOT);
        int start = scheme + 3;
        int end = url.indexOf('/', start);
        String authority = end < 0 ? url.substring(start) : url.substring(start, end);
        int at = authority.lastIndexOf('@');
        if (at < 0) {
            return url;
        }
        boolean ssh = prefix.equals("ssh") || prefix.equals("git+ssh") || prefix.equals("ssh+git");
        String user = authority.substring(0, at);
        if (ssh && !user.contains(":")) {
            return url;
        }
        return url.substring(0, start) + authority.substring(at + 1) + (end < 0 ? "" : url.substring(end));
    }
}
