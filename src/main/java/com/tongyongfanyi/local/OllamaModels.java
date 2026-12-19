package com.tongyongfanyi.local;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 列出本机 Ollama 已安装的模型（GET /api/tags），供「模型选择」页读取本地模型。
 *
 * <p>只列模型名与大小；视觉能力由页面按名字启发式判断（见 {@link ModelPacks#looksVision}），
 * 精确探测仍以运行时 {@code supportsVision()} 为准。
 */
public final class OllamaModels {
    private static final Logger LOGGER = LoggerFactory.getLogger("tongyongfanyi");

    /** 一个已安装的 Ollama 模型 */
    public record Model(String name, long sizeBytes) {
    }

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();

    private OllamaModels() {
    }

    /**
     * 查询 Ollama 已装模型。服务没起、超时或非 Ollama 后端时返回空列表（不抛异常）。
     * 注意：这是网络调用，调用方必须在后台线程执行。
     */
    public static List<Model> list() {
        List<Model> out = new ArrayList<>();
        try {
            String base = BundledRuntime.baseUrl();
            if (base == null || base.isBlank()) {
                return out;
            }
            String url = base + (base.endsWith("/") ? "" : "/") + "api/tags";
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(6)).GET().build();
            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() != 200) {
                return out;
            }
            JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
            JsonArray models = root.getAsJsonArray("models");
            if (models == null) {
                return out;
            }
            for (JsonElement e : models) {
                JsonObject m = e.getAsJsonObject();
                String name = m.has("name") ? m.get("name").getAsString() : "";
                long size = 0;
                if (m.has("size")) {
                    try {
                        size = m.get("size").getAsLong();
                    } catch (Exception ignored) {
                    }
                }
                if (!name.isBlank()) {
                    out.add(new Model(name, size));
                }
            }
        } catch (Exception e) {
            LOGGER.info("读取 Ollama 已装模型失败（服务可能未启动）: {}", e.toString());
        }
        return out;
    }
}
