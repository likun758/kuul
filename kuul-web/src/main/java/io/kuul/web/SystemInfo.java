package io.kuul.web;

import java.util.Map;
import java.util.function.Supplier;

/**
 * What {@code GET /info} reports beyond the profiles.
 *
 * @param version kuul version
 * @param mcpServers MCP server name → {@code CONNECTED} / {@code RECONNECTING}, read live
 */
public record SystemInfo(String version, Supplier<Map<String, String>> mcpServers) {}
