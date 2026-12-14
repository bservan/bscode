package dev.bscode.api.model;

import java.util.Set;

/** A model offered by a {@link ModelProvider}. */
public record ModelInfo(String providerId, String modelId, String displayName, Set<Capability> capabilities) {

    public ModelInfo {
        capabilities = capabilities == null ? Set.of() : Set.copyOf(capabilities);
        displayName = displayName == null ? modelId : displayName;
    }
}
