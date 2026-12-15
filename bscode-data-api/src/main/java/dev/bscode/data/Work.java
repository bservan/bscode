package dev.bscode.data;

import org.osgi.annotation.versioning.ConsumerType;

/** Work in one transaction that returns a result. */
@ConsumerType
@FunctionalInterface
public interface Work<T> {

    T run(Session session);
}
