/**
 * The OpenAI Chat Completions protocol ({@code GET models}, {@code POST chat/completions} streamed), for
 * every server that speaks it: OpenAI, Ollama, LM Studio, vLLM, Grok, DeepSeek, Qwen… A bundle for one
 * vendor extends {@link dev.bscode.provider.kit.openai.ChatCompletionsProvider} and changes only what
 * its vendor does differently.
 */
@Version("1.0.0")
@Export
package dev.bscode.provider.kit.openai;

import org.osgi.annotation.bundle.Export;
import org.osgi.annotation.versioning.Version;
