package dev.bscode.rest;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Dictionary;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.osgi.framework.InvalidSyntaxException;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;

/**
 * Reads another bundle's settings, e.g. to borrow the token an integration signs in with. The values are
 * what the files hold: secrets are references ({@code secret:…}, {@code env:…}), resolve them yourself.
 */
public final class FactoryConfigs {

    private static final Logger LOG = System.getLogger(FactoryConfigs.class.getName());

    private FactoryConfigs() {
    }

    /** Every configuration of a factory PID, ordered by its {@code name}; empty without a ConfigurationAdmin. */
    public static List<Map<String, Object>> list(ConfigurationAdmin admin, String factoryPid) {
        if (admin == null) {
            return List.of();
        }
        try {
            Configuration[] found = admin.listConfigurations("(service.factoryPid=" + factoryPid + ")");
            List<Map<String, Object>> list = new ArrayList<>();
            if (found != null) {
                for (Configuration c : found) {
                    Dictionary<String, Object> d = c.getProperties();
                    if (d != null) {
                        Map<String, Object> m = new HashMap<>();
                        for (String k : Collections.list(d.keys())) {
                            m.put(k, d.get(k));
                        }
                        list.add(m);
                    }
                }
            }
            list.sort(Comparator.comparing(m -> String.valueOf(m.get("name"))));
            LOG.log(Level.DEBUG, "Configurations of {0}: {1}", factoryPid, list.size());
            return list;
        } catch (IOException | InvalidSyntaxException e) {
            LOG.log(Level.DEBUG, "Can't list the configurations of " + factoryPid, e);
            return List.of();
        }
    }

    /** False only when the configuration says {@code enabled=false}. */
    public static boolean enabled(Map<String, Object> config) {
        return !"false".equals(String.valueOf(config.get("enabled")));
    }

    /** A value as text; "" when missing. */
    public static String text(Map<String, Object> config, String key) {
        Object v = config.get(key);
        return v == null ? "" : v.toString().strip();
    }
}
