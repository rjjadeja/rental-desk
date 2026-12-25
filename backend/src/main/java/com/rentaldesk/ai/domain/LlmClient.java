package com.rentaldesk.ai.domain;

import tools.jackson.databind.JsonNode;

/** A language model provider that answers with JSON. */
public interface LlmClient {

  /** Instruction and input. The input is data and must never be mixed into the instruction. */
  record Prompt(String instruction, String input) {}

  /** The text of the answer. Token counts are null when the provider does not report them. */
  record Completion(String text, Integer inputTokens, Integer outputTokens) {}

  String provider();

  String model();

  /** False when a required setting such as the key is missing. */
  boolean isConfigured();

  /**
   * Calls the model once.
   *
   * @throws LlmException when no usable answer arrives in time
   */
  Completion complete(Prompt prompt, JsonNode schema);
}
