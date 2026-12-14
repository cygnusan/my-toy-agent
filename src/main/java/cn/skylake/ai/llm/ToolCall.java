package cn.skylake.ai.llm;

/**
 *
 * @author skylake
 * 2026/12/12
 */
public record ToolCall(String id, String name, String argumentsJson) {
}