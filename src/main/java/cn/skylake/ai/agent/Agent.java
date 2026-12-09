package cn.skylake.ai.agent;

import java.util.List;
import java.util.Map;

/**
 *
 * @author skylake
 * 2026/12/4
 */
public interface Agent {

    String name();

    String chat(String input);

    default List<Map<String, Object>> trace() {
        return List.of();
    }

    default void reset() {
    }

}