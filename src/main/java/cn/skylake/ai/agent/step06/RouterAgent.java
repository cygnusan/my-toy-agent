package cn.skylake.ai.agent.step06;

import cn.skylake.ai.agent.Agent;
import cn.skylake.ai.agent.step03.ReActAgent;
import cn.skylake.ai.agent.step04.ToolCallAgent;
import cn.skylake.ai.llm.*;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 *
 * @author skylake
 * 2026/12/15
 */
public interface RouterAgent extends Agent {

    class Impl implements RouterAgent {

        private final ChatModel model;

        private static final String ROUTER_PROMPT = """
                你是意图识别路由器。分析用户输入，只输出 JSON：
                {"intent": "weather|math|chat", "reason": "一句话里有"}
                - weather: 查询天气
                - math: 四则运算
                - chat: 其他一切的对话
                """;

        public Impl(ChatModel model) {
            this.model = model;
        }


        @Override
        public String name() {
            return "Step06 - 意图识别";
        }

        @Override
        public String chat(String input) {

            String raw = model.chat(List.of(Message.system(ROUTER_PROMPT),
                    Message.user(input))).trim();

            Object decision = tryParse(raw);
            String intent = Json.str(decision, "intent"); //从 JSON 对象中取出 intent 字段

            if (null == intent) intent = "chat";

            return switch (intent) {
                case "weather" -> {
                    String city = extractCity(input);
                    String result = ReActAgent.MockWeather.query(city);
                    yield " [" + city + " ] 现在" + result + "。";
                }
                case "math" -> {
                    yield "计算结果：" + calc(input) + "。";
                }
                default -> {
                    yield model.chat(List.of(Message.system("你是一个友好的中文聊天助手"), Message.user(input)));
                }
            };
        }

        private String extractCity(String text) {
            for (String city : List.of("北京", "上海", "广州", "深圳", "杭州", "成都")) {
                if (text.contains(city)) return city;
            }
            return "北京";
        }

        private String calc(String expr) {
            Matcher m = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*([+\\-*/])\\s*(\\d+(?:\\.\\d+)?)").matcher(expr);
            if (!m.find()) return "未识别的算式";
            double a = Double.parseDouble(m.group(1));
            double b = Double.parseDouble(m.group(3));
            double r = switch (m.group(2)) {
                case "+" -> a + b;
                case "-" -> a - b;
                case "*" -> a * b;
                case "/" -> b == 0 ? Double.NaN : a / b;
                default -> Double.NaN;
            };
            return Double.isNaN(r) ? "无法计算" : (r == Math.floor(r) ? String.valueOf((long) r) : String.valueOf(r));
        }

        private Object tryParse(String raw) {
            try {
                return Json.parse(raw.replaceFirst("^```\\w*\\s*", "").replaceFirst("```\\s*$", "").trim());   //把大模型返回的 JSON 字符串解析成 Java 对象
            } catch (Exception e) {
                return Json.obj();
            }
        }
    }

    public static void main(String[] args) {
        OpenAiChatModel model = Models.openAiOrNull();
        Impl impl = new Impl(model);
        System.out.println(impl.chat("写一首诗"));
        System.out.println(impl.chat("北京天气"));
    }

}