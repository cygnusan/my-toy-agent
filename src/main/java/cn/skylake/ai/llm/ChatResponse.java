package cn.skylake.ai.llm;

import java.util.List;

/**
 *
 * @author skylake
 * 2026/12/14
 */
public record ChatResponse(String content, List<ToolCall> toolCalls) {   //	获取模型请求调用的工具列表

    public boolean hasToolCalls(){     //判断工具是否为空
        return toolCalls != null && !toolCalls.isEmpty();
    }

}