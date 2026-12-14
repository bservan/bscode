/**
 * Translated texts. Every bundle keeps its English texts in {@code OSGI-INF/l10n/bundle.properties};
 * its {@code <bundle>-i18n} fragment adds {@code bundle_<language>.properties} next to it. The same file
 * holds the bundle's Metatype (Settings) texts: declare {@code localization = I18n.LOCALIZATION} and
 * {@code %key} names.
 * <p>
 * The files are plain ASCII: write other characters as &#92;uXXXX escapes (Felix Metatype reads
 * them as ISO-8859-1, Java's ResourceBundle as UTF-8; escapes work for both).
 * <p>
 * Patterns are {@link java.text.MessageFormat} patterns: {@code {0}} is the first argument, and an
 * apostrophe is written {@code ''} (translations may use the typographic ’ instead).
 */
@Export
@Version("1.0.0")
package dev.bscode.i18n;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
