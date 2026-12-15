/**
 * Network settings for every bundle that goes online. Take the {@link dev.bscode.net.NetworkService}
 * (a static, greedy reference: when the settings change it is registered again, so a component
 * restarts with the new ones) and build clients from it instead of {@code HttpClient.newBuilder()}.
 */
@Version("1.0.0")
@Export
package dev.bscode.net;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
