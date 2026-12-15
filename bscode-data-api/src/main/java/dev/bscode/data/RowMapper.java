package dev.bscode.data;

import org.osgi.annotation.versioning.ConsumerType;

/** Turns a row into an object. */
@ConsumerType
@FunctionalInterface
public interface RowMapper<T> {

    T map(Row row);
}
