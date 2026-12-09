package cn.skylake.ai.llm;

/**
 *
 * @author skylake
 *  2026/12/4 20:21
 */
public record Message(String role, String content) {

    public static Message system(String content) {
        return new Message("system", content);
    }

    public static Message user(String content) {
        return new Message("user", content);
    }

    public static Message assistant(String content) {
        return new Message("assistant", content);
    }

}