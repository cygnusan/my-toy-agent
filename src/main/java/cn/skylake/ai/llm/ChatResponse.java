package cn.skylake.ai.llm;

import java.util.List;

/**
 *
 * @author skylake
 * 2026/12/14
 */
public record ChatResponse(String content, List<ToolCall> toolCalls) {

    public boolean hasToolCalls(){     //判断工具是否为空
        return toolCalls != null && !toolCalls.isEmpty();
    }

}