package dev.bscode.provider.openai;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

@ObjectClassDefinition(
        name = "OpenAI-compatible model provider",
        description = "A model server that speaks the OpenAI chat completions API: OpenAI, Ollama, LM Studio, "
                + "vLLM, llama.cpp server, or a gateway on your network. Create one configuration per server.")
public @interface OpenAiCompatibleConfig {

    @AttributeDefinition(name = "Provider id", description = "Unique id, e.g. ollama-local")
    String providerId() default "ollama-local";

    @AttributeDefinition(name = "Display name")
    String displayName() default "Ollama (local)";

    @AttributeDefinition(name = "Base URL", description = "Up to and including /v1")
    String baseUrl() default "http://localhost:11434/v1";

    @AttributeDefinition(name = "API key", type = AttributeType.PASSWORD, required = false,
            description = "Kept in the OS keychain (secret:<key>) or read from an environment variable "
                    + "(env:<NAME>). Leave empty for local servers without authentication.")
    String apiKey() default "";

    @AttributeDefinition(name = "Request timeout (seconds)")
    int requestTimeoutSeconds() default 600;
}
