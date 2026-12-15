package dev.bscode.data;

import java.util.Comparator;
import java.util.List;

/**
 * The migrations of one database, in version order (1, 2, 3… with no gaps).
 * The database remembers which it has applied, so a newer bundle applies only the new ones.
 */
public record Schema(List<Migration> migrations) {

    public Schema {
        migrations = migrations.stream().sorted(Comparator.comparingInt(Migration::version)).toList();
        for (int i = 0; i < migrations.size(); i++) {
            if (migrations.get(i).version() != i + 1) {
                throw new IllegalArgumentException("Migration versions must be 1, 2, 3… without gaps or repeats: "
                        + migrations.stream().map(Migration::version).toList());
            }
        }
    }

    public static Schema of(Migration... migrations) {
        return new Schema(List.of(migrations));
    }

    /** The version a database has once every migration is applied (0 for no migrations). */
    public int version() {
        return migrations.size();
    }
}
