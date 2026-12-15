package dev.bscode.data;

import org.osgi.annotation.versioning.ConsumerType;

/** Work in one transaction without a result. */
@ConsumerType
@FunctionalInterface
public interface Action {

    void run(Session session);
}
