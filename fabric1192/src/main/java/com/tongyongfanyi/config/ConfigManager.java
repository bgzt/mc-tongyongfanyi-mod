package com.tongyongfanyi.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 配置读写。配置文件位于 config/tongyongfanyi.json。
 *
 * <p>1.5.0 换了配置结构（去掉模型相关字段，新增源语言/目标语言/设备）。
 * Gson 读旧文件时对多出来的键是忽略的，缺失的新键用字段默认值补上，
 * 所以不需要迁移代码——旧配置能直接读，保存一次就变成新结构。
 */
public class ConfigManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path path;

    public ConfigManager() {
        this.path = FabricLoader.getInstance().getConfigDir().resolve("tongyongfanyi.json");
    }

    public ModConfig load() {
        if (Files.exists(path)) {
            try {
                ModConfig config = GSON.fromJson(Files.readString(path), ModConfig.class);
                if (config != null) {
                    sanitize(config);
                    return config;
                }
            } catch (Exception e) {
                System.err.println("[通用翻译] 读取配置失败: " + e.getMessage());
            }
        }
        ModConfig defaults = new ModConfig();
        save(defaults);
        return defaults;
    }

    /** 兜住手工改坏的值，避免界面/请求因为一个非法字段直接崩掉 */
    private static void sanitize(ModConfig config) {
        if (!Languages.ids(Languages.SOURCES).contains(config.sourceLanguage)) {
            config.sourceLanguage = "auto";
        }
        if (!Languages.ids(Languages.TARGETS).contains(config.targetLanguage)) {
            config.targetLanguage = "zh-CN";
        }
        if (!"auto".equals(config.device) && !"gpu".equals(config.device) && !"cpu".equals(config.device)) {
            config.device = "auto";
        }
        if (!"auto".equals(config.visionMode) && !"vision".equals(config.visionMode)
                && !"ocr".equals(config.visionMode)) {
            config.visionMode = "auto";
        }
        if (config.translationThreads < 1 || config.translationThreads > 8) {
            config.translationThreads = 1;
        }
        // CPU 推理线程：0=自动，其余 1~32（超线程机器可给到 32）
        if (config.localCpuThreads < 0 || config.localCpuThreads > 32) {
            config.localCpuThreads = 0;
        }
        // API 并发和本地的上限不同：云端不受显存限制，允许开到 16
        if (config.apiThreads < 1 || config.apiThreads > 16) {
            config.apiThreads = 6;
        }
        if (config.timeoutMs < 1000 || config.timeoutMs > 60000) {
            config.timeoutMs = 20000;
        }
        if (config.cacheSize < 128) {
            config.cacheSize = 2048;
        }
        // 自定义模型目录：老配置没有这个字段（gson 给 null）→ 空字符串
        if (config.customModelPath == null) {
            config.customModelPath = "";
        }
        // OCR 扫描半径只能是 16/24/32/48，手工改坏就回到建议值 24
        if (config.ocrRadius != 16 && config.ocrRadius != 24
                && config.ocrRadius != 32 && config.ocrRadius != 48) {
            config.ocrRadius = 24;
        }
        // 优先级只能是 1~6（1 最优先），手工改坏了就回到各自默认档
        config.priorityChat = level(config.priorityChat, 1);
        config.priorityTooltip = level(config.priorityTooltip, 2);
        config.priorityScoreboard = level(config.priorityScoreboard, 3);
        config.priorityScreen = level(config.priorityScreen, 4);
        config.priorityHud = level(config.priorityHud, 5);
        config.priorityItemList = level(config.priorityItemList, 6);

        // 旧默认值迁移：面板默认一缩再缩（420/0.72 → 340/0.52 → 300/0.42 → 260/0.38）。
        // 只迁移「宽高正好是某个旧默认、且没拖拽定位过」的玩家；手动调过的保持原样。
        boolean untouched = config.wikiQaPosX < 0 && config.wikiQaPosY < 0;
        if (untouched && ((config.wikiQaWidth == 420 && Math.abs(config.wikiQaHeightRatio - 0.72) < 0.001)
                || (config.wikiQaWidth == 340 && Math.abs(config.wikiQaHeightRatio - 0.52) < 0.001)
                || (config.wikiQaWidth == 300 && Math.abs(config.wikiQaHeightRatio - 0.42) < 0.001))) {
            config.wikiQaWidth = 260;
            config.wikiQaHeightRatio = 0.38;
        }
        // 历史字数上限：非法值（老配置没有这个字段=gson 给 0）回落到默认 10000。
        // 注意 0 是玩家主动设的「不限制」，这里只处理负数；gson 缺省恰好是 0，
        // 无法区分「没这个字段」和「故意设 0」，所以 <=0 统一当默认，想不限制用一个很小正数代替。
        if (config.wikiQaHistoryLimit <= 0) {
            config.wikiQaHistoryLimit = 10000;
        }
        // 思考档位：老配置没有这个字段（gson 给 null）或非法值 → off。
        // 旧的 boolean wikiQaThinking 已废弃，玩家如需思考重新点一下按钮即可（现在是三态）。
        if (!"standard".equals(config.wikiQaThinkLevel) && !"deep".equals(config.wikiQaThinkLevel)) {
            config.wikiQaThinkLevel = "off";
        }
    }

    private static int level(int value, int fallback) {
        return value < 1 || value > 6 ? fallback : value;
    }

    public void save(ModConfig config) {
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(config));
        } catch (IOException e) {
            System.err.println("[通用翻译] 保存配置失败: " + e.getMessage());
        }
    }
}
