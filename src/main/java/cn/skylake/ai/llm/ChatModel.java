package cn.skylake.ai.llm;

import java.util.List;

/**
 *
 * @author skylake
 * 2026/12/4 20:21
 */
public interface ChatModel {

    String chat(List<Message> messages);

}