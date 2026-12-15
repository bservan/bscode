/**
 * Local programs: {@link dev.bscode.process.CommandLine} turns a command line typed by the user into a
 * program and arguments, {@link dev.bscode.process.ProcessTree} stops a program with every process it
 * started (launchers such as npx, uvx or docker run the real program as a child).
 */
@Export
@Version("1.1.0")
package dev.bscode.process;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
