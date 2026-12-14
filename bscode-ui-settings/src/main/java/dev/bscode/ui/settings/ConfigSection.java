package dev.bscode.ui.settings;

import org.osgi.service.metatype.ObjectClassDefinition;

/**
 * One settings section: a configuration described by a plugin's Metatype.
 *
 * @param factory true when the user can create several instances (e.g. several model servers)
 */
record ConfigSection(String pid, boolean factory, ObjectClassDefinition ocd, String bundleName) {

    @Override
    public String toString() {
        return ocd.getName();
    }
}
