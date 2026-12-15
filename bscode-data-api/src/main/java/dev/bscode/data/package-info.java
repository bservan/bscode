/**
 * Data access for bundles that store data, independent of the database behind it.
 * <p>
 * A bundle gets its own {@link dev.bscode.data.Database} from the {@link dev.bscode.data.Databases}
 * service, with the {@link dev.bscode.data.Schema} it needs, and works in transactions through a
 * {@link dev.bscode.data.Session}:
 * <pre>
 * Database db = databases.open("notes", Schema.of(
 *         Migration.of(1, "notes table", s -&gt; s.execute("CREATE TABLE note (id VARCHAR(36) PRIMARY KEY, text TEXT)"))));
 * List&lt;String&gt; texts = db.read(s -&gt; s.query("SELECT text FROM note", row -&gt; row.getString("text")));
 * db.execute(s -&gt; s.update("INSERT INTO note (id, text) VALUES (?, ?)", id, text));
 * </pre>
 * Every call blocks: never make one on the FX thread.
 */
@Version("1.0.0")
@Export
package dev.bscode.data;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
