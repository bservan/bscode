package dev.bscode.git.cli;

/** Reads {@code git status --porcelain=v2 --branch -z}. */
final class StatusParser {

    String head;
    String branch;
    String upstream;
    int ahead;
    int behind;
    int changed;

    static StatusParser parse(String out) {
        StatusParser p = new StatusParser();
        String[] records = out.split("\0");
        for (int i = 0; i < records.length; i++) {
            String r = records[i];
            if (r.startsWith("# branch.oid ")) {
                String oid = r.substring("# branch.oid ".length());
                p.head = oid.equals("(initial)") ? null : oid;
            } else if (r.startsWith("# branch.head ")) {
                String name = r.substring("# branch.head ".length());
                p.branch = name.equals("(detached)") ? null : name;
            } else if (r.startsWith("# branch.upstream ")) {
                p.upstream = r.substring("# branch.upstream ".length());
            } else if (r.startsWith("# branch.ab ")) {
                for (String part : r.substring("# branch.ab ".length()).split(" ")) {
                    if (part.startsWith("+")) {
                        p.ahead = Integer.parseInt(part.substring(1));
                    } else if (part.startsWith("-")) {
                        p.behind = Integer.parseInt(part.substring(1));
                    }
                }
            } else if (r.startsWith("1 ") || r.startsWith("u ") || r.startsWith("? ")) {
                p.changed++;
            } else if (r.startsWith("2 ")) {
                p.changed++;
                i++; // a rename or copy: its original path is the next record
            }
        }
        return p;
    }
}
