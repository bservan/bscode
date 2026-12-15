/**
 * What model provider bundles share. A provider component extends {@link dev.bscode.provider.kit.HttpModelProvider}
 * (it is then also its {@link dev.bscode.connection.Connection}), keeps its own DS references and
 * settings, calls {@code open(...)} from its activate method and {@code close()} from its deactivate
 * method, and streams answers with a {@link dev.bscode.provider.kit.StreamingCall}.
 */
@Version("1.0.0")
@Export
package dev.bscode.provider.kit;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
