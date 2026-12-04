package io.kuul.tool.mcp;

import tools.jackson.databind.JsonNode;

/**
 * A tool as an MCP server lists it.
 *
 * @param name name on the server
 * @param description shown to the model
 * @param inputSchema JSON Schema of the arguments
 * @param readOnly the server declares {@code readOnlyHint: true}
 */
public record RemoteTool(String name, String description, JsonNode inputSchema, boolean readOnly) {}
