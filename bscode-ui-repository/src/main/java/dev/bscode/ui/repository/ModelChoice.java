package dev.bscode.ui.repository;

import dev.bscode.api.agent.ModelRef;

/** A model to review with, as the picker shows it. */
record ModelChoice(ModelRef ref, String label) {

    @Override
    public String toString() {
        return label;
    }
}
