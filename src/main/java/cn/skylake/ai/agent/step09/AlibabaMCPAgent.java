package cn.skylake.ai.agent.step09;

import cn.skylake.ai.agent.Agent;
import cn.skylake.ai.llm.ChatModel;
import cn.skylake.ai.llm.Json;
import cn.skylake.ai.llm.Message;
import cn.skylake.ai.llm.Models;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Step09 · 阿里云 WebSearch MCP 真实对接
 *
 * 保留 ToyAgent 原有 Agent / ChatModel / Message 架构，
 * 将底层旧版 SSE MCP Client 替换为新版 Streamable HTTP Client。
 *
 * 环境变量：
 * DASHSCOPE_API_KEY=你的阿里云百炼 API Key
 */
public interface AlibabaMCPAgent extends Agent {

    class Impl implements AlibabaMCPAgent {

        private final ChatModel model;
        private final List<Map<String, Object>> lastTrace = new ArrayList<>();   //这是一个执行记录集合。它最主要的用途是让外部知道 Agent 内部到底经历了什么。

        public Impl(ChatModel model) {
            this.model = model;
        }

        @Override
        public String name() {
            return "Step09 · 阿里云 WebSearch MCP";
        }

        @Override
        public String chat(String input) {
            lastTrace.clear();

            String apiKey = Models.jevApiKey();
            if (apiKey == null || apiKey.isBlank()) {
                return "MCP 调用失败：请先在 config.properties 中配置 jev-api-key";
            }

            String mcpUrl = "https://dashscope.aliyuncs.com/api/v1/mcps/WebSearch/mcp";

            try (StreamableHttpMcpClient client =
                         new StreamableHttpMcpClient(mcpUrl, apiKey)) {

                // 1. 初始化 MCP 会话
                Map<?, ?> serverInfo = client.initialize();
                lastTrace.add(trace(
                        "mcp",
                        "Streamable HTTP 初始化",
                        "Server: " + Json.str(serverInfo, "name")
                                + " v" + Json.str(serverInfo, "version")
                ));

                // 2. 从 MCP Server 动态发现工具
                List<Map<String, String>> tools = client.listTools();

                StringBuilder toolDocs = new StringBuilder();
                for (Map<String, String> tool : tools) {
                    toolDocs.append("- ")
                            .append(tool.get("name"))
                            .append("(参数: ")
                            .append(tool.get("parameters"))
                            .append("): ")
                            .append(tool.get("description"))
                            .append("\n");
                }

                lastTrace.add(trace(
                        "mcp",
                        "tools/list 工具发现",
                        "服务端返回 " + tools.size() + " 个工具: "
                                + tools.stream()
                                .map(t -> t.get("name"))
                                .reduce((a, b) -> a + ", " + b)
                                .orElse("")
                ));

                // 3. 将远程工具说明交给 LLM，让模型决定是否搜索
                String decidePrompt = """
                        你是一个可以使用阿里云联网搜索工具的智能体。
                        以下是 MCP Server 实际提供的工具：
                        %s

                        规则：
                        1. 如果用户的问题需要最新信息、网页资料或事实核验，优先调用联网搜索工具。
                        2. 如果需要调用工具，只输出一个 JSON 对象，不要输出 Markdown 代码块：
                           {"method":"tools/call","params":{"name":"工具名称","arguments":{"参数名":"参数值"}}}
                        3. arguments 必须符合工具参数定义，不能编造参数。
                        4. 如果不需要搜索，直接用自然语言回答。
                        """.formatted(toolDocs);

                String raw = model.chat(List.of(
                        Message.system(decidePrompt),
                        Message.user(input)
                )).trim();

                Object decision = tryParse(raw);  //解析大模型返回结果

                // 4. 判断 LLM 是否要求调用 MCP 工具
                if (decision instanceof Map<?, ?> decisionMap
                        && "tools/call".equals(Json.str(decisionMap, "method"))) {

                    Object paramsObject = decisionMap.get("params");
                    if (!(paramsObject instanceof Map<?, ?> params)) {
                        return "模型返回的工具调用格式不正确：缺少 params";
                    }
                    //"params": {
                    //    "name": "web_search",
                    //    "arguments": {
                    //        "query": "Java 17"
                    //    }
                    //}

                    String toolName = String.valueOf(params.get("name"));
                    Object arguments = params.get("arguments");

                    if (toolName.isBlank() || arguments == null) {
                        return "模型返回的工具调用格式不正确：缺少工具名称或 arguments";
                    }

                    String argumentsJson = Json.write(arguments);  //将 Java 对象重新转换成 JSON 字符串。

                    lastTrace.add(trace(
                            "tool",
                            "tools/call 工具调用",
                            toolName + " " + clip(argumentsJson, 200)
                    ));

                    // 5. 通过 Streamable HTTP 调用阿里云远程工具
                    String toolResult = client.callTool(toolName, argumentsJson);

                    lastTrace.add(trace(
                            "observation",
                            "MCP Server 返回搜索结果",
                            clip(toolResult, 1000)
                    ));

                    // 6. 把工具结果交给 LLM，生成最终回答
                    String answer = model.chat(List.of(
                            Message.system("""
                                    你是一个严谨的智能助手。
                                    请根据用户问题和联网搜索工具返回的内容回答。
                                    优先使用搜索结果中的事实，不要编造搜索结果中没有的信息。
                                    如果搜索结果包含来源链接，请在回答中保留相关链接。
                                    """),
                            Message.user(input + "\n\n联网搜索结果：\n" + toolResult)
                    ));

                    lastTrace.add(trace(
                            "final",
                            "生成最终回答",
                            "LLM 已结合阿里云 WebSearch MCP 返回的结果生成回答"
                    ));

                    return answer;
                }

                // 模型认为不需要调用工具，直接返回模型回答
                lastTrace.add(trace(
                        "final",
                        "直接回答",
                        "模型判断本次问题无需调用 MCP"
                ));
                return raw;

            } catch (Exception e) {
                lastTrace.add(trace(
                        "error",
                        "MCP 调用异常",
                        clip(e.getClass().getSimpleName() + ": " + e.getMessage(), 500)
                ));
                return "阿里云 WebSearch MCP 调用失败: " + e.getMessage();
            }
        }

        private static Object tryParse(String raw) {
            try {
                String cleaned = raw
                        .replaceFirst("^```\\w*\\s*", "")
                        .replaceFirst("```\\s*$", "")
                        .trim();
                return Json.parse(cleaned);
            } catch (Exception e) {
                return Json.obj();
            }
        }

        private static Map<String, Object> trace(
                String type, String label, String detail) {
            Map<String, Object> item = Json.obj();
            item.put("type", type);
            item.put("label", label);
            item.put("detail", detail);
            return item;
        }

        private static String clip(String value, int maxLength) {
            if (value == null) {
                return "";
            }
            return value.length() > maxLength
                    ? value.substring(0, maxLength) + "…"
                    : value;
        }

        @Override
        public List<Map<String, Object>> trace() {
            return List.copyOf(lastTrace);
        }
    }

    /**
     * 阿里云新版 MCP Client。
     *
     * 与旧版 SSE 的区别：
     * - 不再 GET /sse 建立独立 SSE 长连接；
     * - 使用 POST 向同一个 MCP endpoint 发送 JSON-RPC；
     * - 响应可以是 application/json，也可以是 text/event-stream；
     * - 通过 Mcp-Session-Id 维护会话（如果服务端返回该响应头）。
     */
    final class StreamableHttpMcpClient implements AutoCloseable {

        private static final String PROTOCOL_VERSION = "2025-03-26";

        private final HttpClient httpClient;
        private final URI endpoint;
        private final String apiKey;

        private String sessionId;
        private String negotiatedProtocolVersion = PROTOCOL_VERSION;
        private int nextId = 1;
        private boolean initialized;

        public StreamableHttpMcpClient(String mcpUrl, String apiKey) {
            this.endpoint = URI.create(mcpUrl);
            this.apiKey = apiKey;
            this.httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(20))
                    .build();
        }

        /**
         * MCP 初始化握手：
         * initialize -> notifications/initialized
         */
        public Map<?, ?> initialize() throws Exception {
            Map<String, Object> clientInfo = Json.obj();
            clientInfo.put("name", "toyagent");
            clientInfo.put("version", "1.0");

            Map<String, Object> params = Json.obj();
            params.put("protocolVersion", PROTOCOL_VERSION);
            params.put("capabilities", Json.obj());
            params.put("clientInfo", clientInfo);

            Map<?, ?> response = request("initialize", params, Duration.ofSeconds(30));

            Object resultObject = response.get("result");
            if (!(resultObject instanceof Map<?, ?> result)) {
                throw new IllegalStateException(
                        "MCP initialize 响应缺少 result: " + Json.write(response));
            }

            Object version = result.get("protocolVersion");
            if (version != null) {
                negotiatedProtocolVersion = String.valueOf(version);
            }

            Object serverInfoObject = result.get("serverInfo");
            Map<?, ?> serverInfo = serverInfoObject instanceof Map<?, ?> info
                    ? info : Json.obj();

            // initialize 成功后，后续请求（包括 initialized 通知）带上协商后的协议版本
            initialized = true;
            notify("notifications/initialized");

            return serverInfo;
        }

        /**
         * 发现 MCP Server 提供的工具。
         */
        public List<Map<String, String>> listTools() throws Exception {
            ensureInitialized();

            Map<?, ?> response = request(
                    "tools/list",
                    Json.obj(),
                    Duration.ofSeconds(30)
            );

            Object resultObject = response.get("result");
            if (!(resultObject instanceof Map<?, ?> result)) {
                throw new IllegalStateException(
                        "tools/list 响应缺少 result: " + Json.write(response));
            }

            List<Map<String, String>> tools = new ArrayList<>();
            Object toolsObject = result.get("tools");

            if (toolsObject instanceof List<?> toolList) {
                for (Object item : toolList) {
                    if (!(item instanceof Map<?, ?> tool)) {
                        continue;
                    }

                    Map<String, String> info = new LinkedHashMap<>();
                    info.put("name", Json.str(tool, "name"));
                    info.put("description", Json.str(tool, "description"));

                    // 将 inputSchema 转成简要参数说明，提供给 LLM
                    info.put("parameters", summarizeSchema(tool.get("inputSchema")));

                    tools.add(info);
                }
            }

            return tools;
        }

        /**
         * 调用 MCP Server 上的指定工具。
         */
        public String callTool(String name, String argumentsJson) throws Exception {
            ensureInitialized();

            Map<String, Object> params = Json.obj();
            params.put("name", name);
            params.put(
                    "arguments",
                    Json.parse(argumentsJson == null || argumentsJson.isBlank()
                            ? "{}" : argumentsJson)
            );

            Map<?, ?> response = request(
                    "tools/call",    //MCP 调用的方法
                    params,                  //工具名称和参数
                    Duration.ofSeconds(120)   //HTTP 请求超时时间
            );

            Object resultObject = response.get("result");
            if (!(resultObject instanceof Map<?, ?> result)) {
                throw new IllegalStateException(
                        "tools/call 响应缺少 result: " + Json.write(response));
            }

            StringBuilder output = new StringBuilder();
            Object contentObject = result.get("content");

            if (contentObject instanceof List<?> contentList) {
                for (Object block : contentList) {
                    if (block instanceof Map<?, ?> contentBlock) {
                        String text = Json.str(contentBlock, "text");
                        if (text != null && !text.isBlank()) {
                            if (!output.isEmpty()) {
                                output.append('\n');
                            }
                            output.append(text);
                        }
                    }
                }
            }

            String text = output.toString();
            if (Boolean.TRUE.equals(result.get("isError"))) {
                return "工具执行出错: " + text;
            }

            return text.isBlank() ? Json.write(result) : text;
        }

        /**
         * 发送有 request id 的 JSON-RPC 请求。
         * Streamable HTTP 的典型响应是 JSON；这里同时兼容 SSE 响应体。
         */
        private Map<?, ?> request(
                String method,
                Object params,
                Duration timeout) throws Exception {

            int id = nextId++;

            Map<String, Object> rpc = Json.obj();
            rpc.put("jsonrpc", "2.0");
            rpc.put("id", id);
            rpc.put("method", method);
            if (params != null) {
                rpc.put("params", params);
            }

            HttpResponse<String> response = post(Json.write(rpc), timeout);

            if (response.statusCode() == 202) {
                throw new IllegalStateException(
                        "服务端返回 HTTP 202（已接受但没有同步 JSON-RPC 响应），"
                                + "当前简化客户端未实现独立 GET 流接收响应。method=" + method);
            }

            String responseBody = extractJsonRpcBody(
                    response.body(),
                    response.headers().firstValue("Content-Type").orElse("")
            );

            Object parsed = Json.parse(responseBody);
            if (!(parsed instanceof Map<?, ?> responseMap)) {
                throw new IllegalStateException(
                        "MCP 返回的 JSON-RPC 响应不是对象: " + responseBody);
            }

            Object error = responseMap.get("error");
            if (error != null) {
                throw new IllegalStateException(
                        "MCP JSON-RPC 错误: " + Json.write(error));
            }

            Object responseId = responseMap.get("id");
            if (responseId instanceof Number number && number.intValue() != id) {
                throw new IllegalStateException(
                        "JSON-RPC 响应 id 不匹配，request=" + id + "，response=" + responseId);
            }

            return responseMap;
        }

        /**
         * 发送无 id、无需响应的 MCP 通知。
         */
        private void notify(String method) throws Exception {
            Map<String, Object> rpc = Json.obj();
            rpc.put("jsonrpc", "2.0");
            rpc.put("method", method);

            HttpResponse<String> response = post(
                    Json.write(rpc),
                    Duration.ofSeconds(30)
            );

            int status = response.statusCode();
            if (status != 200 && status != 202 && status != 204) {
                throw new IllegalStateException(
                        "MCP 通知发送失败 HTTP " + status + ": " + response.body());
            }
        }

        /**
         * Streamable HTTP 的统一 POST 出口。
         */
        private HttpResponse<String> post(
                String body,
                Duration timeout) throws Exception {

            HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint)
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream");

            // 初始化完成后，后续请求带上服务端分配的会话 ID
            if (sessionId != null && !sessionId.isBlank()) {
                builder.header("Mcp-Session-Id", sessionId);
            }

            // initialize 请求本身不带该请求头；后续请求带协商后的协议版本
            if (initialized) {
                builder.header("MCP-Protocol-Version", negotiatedProtocolVersion);
            }

            HttpRequest request = builder
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(
                    request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );

            // 服务端可能在 initialize 响应中分配 session id
            response.headers()
                    .firstValue("Mcp-Session-Id")
                    .ifPresent(value -> sessionId = value);  //从 HTTP 响应头中获取 Session ID。如果服务端返回了，就保存下来

            int status = response.statusCode();
            if (status != 200 && status != 202 && status != 204) {
                throw new IllegalStateException(
                        "MCP HTTP 请求失败，status=" + status
                                + "，body=" + response.body());
            }

            return response;
        }

        /**
         * JSON 响应直接返回；SSE 响应则提取 data: 中的 JSON-RPC 消息。
         */
        private static String extractJsonRpcBody(String body, String contentType) {
            if (body == null || body.isBlank()) {
                throw new IllegalStateException("MCP 返回了空响应体");
            }

            if (!contentType.toLowerCase().contains("text/event-stream")) {   //application/json
                return body.trim();
            }

            StringBuilder data = new StringBuilder();
            for (String line : body.split("\\R")) {
                if (line.startsWith("data:")) {
                    if (!data.isEmpty()) {
                        data.append('\n');
                    }
                    data.append(line.substring(5).trim());
                } else if (line.isBlank() && !data.isEmpty()) {
                    break;
                }
            }

            if (data.isEmpty()) {
                throw new IllegalStateException("MCP SSE 响应中没有 data 字段: " + body);
            }

            return data.toString();
        }

        /**
         * 从 MCP inputSchema 中提取参数名和必填项。
         */
        private static String summarizeSchema(Object schemaObject) {
            if (!(schemaObject instanceof Map<?, ?> schema)) {
                return "";
            }

            List<String> parts = new ArrayList<>();
            List<String> required = new ArrayList<>();

            Object requiredObject = schema.get("required");
            if (requiredObject instanceof List<?> requiredList) {
                for (Object item : requiredList) {
                    required.add(String.valueOf(item));
                }
            }

            Object propertiesObject = schema.get("properties");
            if (propertiesObject instanceof Map<?, ?> properties) {
                for (Object key : properties.keySet()) {
                    String name = String.valueOf(key);
                    parts.add(required.contains(name)
                            ? name + "(必填)"
                            : name);
                }
            }

            return String.join("、", parts);
        }

        private void ensureInitialized() {
            if (!initialized) {
                throw new IllegalStateException("请先调用 initialize() 初始化 MCP 会话");
            }
        }

        @Override
        public void close() {
            // JDK HttpClient 没有需要显式关闭的底层流；
            // 本 Client 使用请求-响应模式，无后台 SSE 读取线程。
        }
    }

    /**
     * 本地测试入口。
     * 运行前配置 DASHSCOPE_API_KEY，以及 ToyAgent 原有的模型配置。
     */
    static void main(String[] args) {
        ChatModel model = cn.skylake.ai.llm.Models.openAiOrNull();

        String input = args.length > 0
                ? String.join(" ", args)
                : "搜索一下 Java 17 最近的技术动态";

        System.out.println("[输入] " + input);
        System.out.println("[输出] " + new Impl(model).chat(input));
    }
}
