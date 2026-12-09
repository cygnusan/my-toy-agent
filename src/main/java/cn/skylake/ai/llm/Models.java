package cn.skylake.ai.llm;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Models 类是一个工具类，用于加载配置并创建 OpenAI 聊天模型实例。
 * 它从配置文件中读取必要的参数，并提供一个静态方法来获取模型实例。
 *
 * @author skylake
 * 2026/12/4 20:21
 */
public final class Models {

    // 存储基础URL的静态变量
    private static String baseUrl;
    // 存储API密钥的静态变量
    private static String apiKey;
    // 存储模型名称的静态变量
    private static String modelName;

    // 静态代码块，在类加载时执行，用于加载配置
    static {
        load();
    }

    /**
     * 从配置文件中加载配置信息
     * 使用Properties类读取config.properties文件，并设置相关属性
     * 如果文件读取失败，则抛出RuntimeException
     */
    private static void load() {
        // 创建Properties对象用于加载配置
        Properties properties = new Properties();
        // 定义配置文件路径
        Path conf = Path.of("config.properties");

        try (InputStream in = Files.newInputStream(conf)) {
            // 从输入流中加载属性
            properties.load(in);
        } catch (IOException e) {
            // 如果发生IO异常，包装为RuntimeException抛出
            throw new RuntimeException(e);
        }

        // 从配置中获取并设置各个属性
        baseUrl = properties.getProperty("base-url");
        apiKey = properties.getProperty("api-key");
        modelName = properties.getProperty("model");
    }

    /**
     * 创建并返回一个OpenAiChatModel实例
     * 使用加载的配置信息创建模型
     * @return 配置好的OpenAiChatModel实例，如果配置不完整可能为null
     */
    public static OpenAiChatModel openAiOrNull() {
        return new OpenAiChatModel(baseUrl, apiKey, modelName);
    }

}