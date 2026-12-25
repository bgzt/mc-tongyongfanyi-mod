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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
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

    // 只查本机 Ollama：强制直连，避免系统代理把 127.0.0.1 的请求转成 502/超时
    private static final HttpClient HTTP = BundledRuntime.loopbackHttpClient(Duration.ofSeconds(3));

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

    /**
     * 找出一个目录里 Ollama 模型根目录（含 {@code manifests/} 与 {@code blobs/}）。
     *
     * <p>支持的选法：
     * <ul>
     *   <li>直接选 Ollama 的 models 目录（里面是 manifests/ + blobs/）；</li>
     *   <li>选 {@code manifests} 目录本身（取它的父目录当根）；</li>
     *   <li>选一个父文件夹，其直接子文件夹里有一个是 Ollama 模型目录。</li>
     * </ul>
     * 不是 Ollama 模型目录时返回 null。
     */
    public static Path resolveModelsRoot(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) {
            return null;
        }
        if (Files.isDirectory(dir.resolve("manifests"))) {
            return dir;
        }
        Path name = dir.getFileName();
        if (name != null && "manifests".equalsIgnoreCase(name.toString())) {
            Path parent = dir.getParent();
            if (parent != null && Files.isDirectory(parent)) {
                return parent;
            }
        }
        try (java.util.stream.Stream<Path> kids = Files.list(dir)) {
            return kids.filter(Files::isDirectory)
                    .filter(c -> Files.isDirectory(c.resolve("manifests")))
                    .findFirst().orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 扫描一个 Ollama 模型目录里已装的模型（纯读 manifests，不联网）。
     * 目录不是 Ollama 模型目录时返回空列表。
     */
    public static List<Model> listFromDir(Path dir) {
        List<Model> out = new ArrayList<>();
        Path root = resolveModelsRoot(dir);
        if (root == null) {
            return out;
        }
        Path manifests = root.resolve("manifests");
        try (java.util.stream.Stream<Path> walk = Files.walk(manifests, 6)) {
            walk.filter(Files::isRegularFile).forEach(p -> {
                try {
                    Path rel = manifests.relativize(p);
                    if (rel.getNameCount() < 4) {
                        return;
                    }
                    // 布局：<host>/<namespace>/<name>/<tag>（library 的 namespace 是 library）
                    String host = rel.getName(0).toString();
                    String ns = rel.getName(1).toString();
                    String name = rel.getName(2).toString();
                    String tag = rel.getName(3).toString();
                    String full = "library".equals(ns) ? (name + ":" + tag) : (ns + "/" + name + ":" + tag);
                    if (!"registry.ollama.ai".equalsIgnoreCase(host)) {
                        full = host + "/" + full;
                    }
                    out.add(new Model(full, manifestSize(p)));
                } catch (RuntimeException ignored) {
                    // 单个损坏的 manifest 跳过
                }
            });
        } catch (Exception e) {
            LOGGER.warn("扫描 Ollama 模型目录失败（{}）: {}", root, e.toString());
        }
        out.sort(Comparator.comparing(Model::name));
        return out;
    }

    /** manifest JSON 里的层大小合计（模型包体积） */
    private static long manifestSize(Path manifest) {
        long size = 0;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(manifest, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray layers = o.getAsJsonArray("layers");
            if (layers != null) {
                for (JsonElement e : layers) {
                    if (e != null && e.isJsonObject() && e.getAsJsonObject().has("size")) {
                        size += e.getAsJsonObject().get("size").getAsLong();
                    }
                }
            }
            JsonObject cfg = o.getAsJsonObject("config");
            if (cfg != null && cfg.has("size")) {
                size += cfg.get("size").getAsLong();
            }
        } catch (Exception ignored) {
            // 损坏的 manifest 大小按 0
        }
        return size;
    }
}
