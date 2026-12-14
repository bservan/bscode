package dev.bscode.api.model;

@FunctionalInterface
public interface Cancellable {
    void cancel();
}
