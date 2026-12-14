package dev.bscode.api.agent;

/** Which model to use: a provider id plus a model id within it. */
public record ModelRef(String providerId, String modelId) {
}
