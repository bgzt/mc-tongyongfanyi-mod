package com.tongyongfanyi.local;

import com.tongyongfanyi.config.ModConfig;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 通用模型包的发现与选择。
 *
 * <p><b>模型包不是 Minecraft 模组</b>：它就是一个标准 zip，不依赖 Fabric、不需要
 * {@code fabric.mod.json}，放在 {@code mods/} 里也不会被 Fabric 当成模组加载
 * （Fabric 只扫带元数据的 jar）。任何工具都能解压查看内容，只有本模组会读它。
 *
 * <p>包内结构（全部 STORED，无需解压即可流式读取）：
 * <pre>
 *   model-pack.json                 通用元数据（名称、引擎、模型名）
 *   tongyongfanyi/model.properties  模组读取的模型名/显示名
 *   tongyongfanyi/payload.zip       Ollama 运行时 + 模型 manifest/blobs
 * </pre>
 *
 * <p>扫描位置（按顺序）：
 * <ol>
 *   <li>{@code mods/*.zip}</li>
 *   <li>{@code config/tongyongfanyi/model-packs/*.zip}</li>
 * </ol>
 * <b>文件名可以随便起</b>：不再要求 {@code tongyongfanyi-model-} 前缀，任何 zip 都会被打开看一眼，
 * 只有内部含 {@code tongyongfanyi/model.properties} 的才算模型包（见 {@link #read}）。
 * 运行时包只含 runtime.properties、资源包/其它 mod 的 zip 都没有 model.properties，会被自动跳过。
 * 身份信息（id / 显示名 / Ollama 模型名）全在包内，改文件名不影响识别与已保存的选择。
 *
 * <p>选择顺序：{@link ModConfig#modelPack} 指定的 id（用户选过）→ 否则默认取
 * {@code mods/} 里<b>文件最小</b>的模型包。理由：多个包并存时小的启动快、占显存少，
 * 作为未选择时的默认值最稳妥；用户一旦在设置页选过，就固定用用户的选择。
 */
public final class ModelPacks {
    private static final Logger LOGGER = LoggerFactory.getLogger("tongyongfanyi");

    private static final String PROPS = "tongyongfanyi/model.properties";
    /** 新模型包：只含模型（manifest + blobs），运行时在代码包里 */
    private static final String MODELS_ZIP = "tongyongfanyi/models.zip";
    /** 旧模型包：整包 payload（运行时 + 模型） */
    private static final String PAYLOAD = "tongyongfanyi/payload.zip";
    /**
     * 扫描用的文件名通配：任意 zip 都打开检查内部是否有 model.properties。
     * 不再靠前缀区分，玩家可自由给模型包改名；非模型包（运行时包/资源包/其它 zip）
     * 因缺少 model.properties 会被 {@link #read} 跳过。
     */
    private static final String FILE_GLOB = "*.zip";

    /** 一个可用的模型包。{@code id} 来自 model-pack.json / model.properties / 文件名。 */
    public record Pack(String id, String name, String label, Path zip, Properties props) {
        public boolean hasPayload() {
            try (ZipFile z = new ZipFile(zip.toFile())) {
                return z.getEntry(MODELS_ZIP) != null || z.getEntry(PAYLOAD) != null;
            } catch (Exception ignored) {
                return false;
            }
        }

        /** 新格式：模型包里只有 models.zip，没有运行时 */
        public boolean hasModelsZip() {
            try (ZipFile z = new ZipFile(zip.toFile())) {
                return z.getEntry(MODELS_ZIP) != null;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    private static volatile List<Pack> cache;
    private static volatile long scannedAt;
    private static volatile Pack active;
    /** 玩家在「模型选择」页设置的自定义目录（里面可以放模型包 zip，或 Ollama 模型目录）；null=未设置 */
    private static volatile Path customDir;

    private ModelPacks() {
    }

    /**
     * 设置自定义模型目录（设置页选完文件夹 / 启动时读配置都要调用）。
     * 目录不存在/非法/为空按未设置处理；目录变化会立即使扫描缓存失效。
     */
    public static void setCustomDir(String path) {
        Path p = null;
        if (path != null && !path.isBlank()) {
            try {
                Path q = Path.of(path.trim()).toAbsolutePath().normalize();
                if (Files.isDirectory(q)) {
                    p = q;
                }
            } catch (RuntimeException ignored) {
                // 非法路径当未设置
            }
        }
        if (!java.util.Objects.equals(p, customDir)) {
            customDir = p;
        }
        // 每次都让扫描缓存失效：玩家可能刚往自定义目录里放了新模型包，回到设置页要立刻看到。
        // 本方法只在打开设置页/重建列表/服务启动时调用，不是每帧，重扫磁盘开销可忽略。
        cache = null;
        scannedAt = 0L;
    }

    /** 当前生效的自定义模型目录（不存在/未设置返回 null） */
    public static Path customDir() {
        return customDir;
    }

    /** 扫描所有模型包，按文件大小升序（小的在前）。结果缓存 5 秒，避免设置页每帧重扫磁盘。 */
    public static List<Pack> all() {
        long now = System.currentTimeMillis();
        List<Pack> hit = cache;
        if (hit != null && now - scannedAt < 5_000L) {
            return hit;
        }
        List<Pack> found = new ArrayList<>();
        // 同一个 id 只保留先扫到的那份（mods → 配置目录 → 自定义目录）：
        // 自定义目录里放了个和 mods 里同 id 的包时，不重复列出、选择也不产生歧义。
        java.util.Set<String> seenIds = new java.util.HashSet<>();
        for (Path dir : candidateDirs()) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, FILE_GLOB)) {
                for (Path p : stream) {
                    if (!Files.isRegularFile(p)) {
                        continue;
                    }
                    Pack pack = read(p);
                    if (pack != null && seenIds.add(pack.id())) {
                        found.add(pack);
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("扫描模型包目录 {} 失败: {}", dir, e.toString());
            }
        }
        // 按文件实际大小升序：未选择时默认用最小的包（启动快、省显存）。
        // 读不到大小（异常）时当无穷大排最后。同大小再按 label，保证顺序稳定。
        found.sort(Comparator
                .comparingLong((Pack p) -> {
                    try {
                        return Files.size(p.zip());
                    } catch (Exception e) {
                        return Long.MAX_VALUE;
                    }
                })
                .thenComparing(Pack::label, String.CASE_INSENSITIVE_ORDER));
        cache = List.copyOf(found);
        scannedAt = now;
        return cache;
    }

    private static List<Path> candidateDirs() {
        Path game = FabricLoader.getInstance().getGameDir();
        List<Path> dirs = new ArrayList<>();
        dirs.add(game.resolve("mods"));
        dirs.add(game.resolve("config").resolve("tongyongfanyi").resolve("model-packs"));
        Path c = customDir;
        if (c != null) {
            dirs.add(c);
        }
        return dirs;
    }

    /** 当前生效的模型包；没有模型包时返回 null（此时只能用代码包自带的 payload）。 */
    public static Pack active() {
        Pack a = active;
        if (a != null) {
            return a;
        }
        List<Pack> list = all();
        return list.isEmpty() ? null : list.get(0);
    }

    /** 兼容旧字段：现在所有视觉包都能当翻译主模型，这个方法不再用于排除任何包。 */
    public static boolean isVisionPack(Pack p) {
        return looksVision(p == null || p.props() == null ? "" : p.props().getProperty("name", ""));
    }

    /**
     * 仅凭模型名判断是否带视觉能力（设置页列表用，无需启动模型服务）。
     *
     * <p>识别我们自己打的视觉版（tyfy-qwen35v:*）以及官方带视觉塔的家族
     * （Qwen3.5 / Qwen-VL / LLaVA 等）。启发式判断；运行期以
     * {@code OllamaNativeTranslator.supportsVision()} 的 /api/show 探测为准。
     */
    public static boolean looksVision(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return false;
        }
        String n = modelName.trim().toLowerCase(java.util.Locale.ROOT);
        if (n.contains("text-only")) {
            return false;
        }
        // 我们自己的视觉版：tyfy-qwen35v:0.8b / :2b
        if (n.startsWith("tyfy-qwen35v:")) {
            return true;
        }
        return n.contains("qwen3.5") || n.contains("qwen3-vl") || n.contains("qwen2-vl")
                || n.contains("qwen-vl") || n.contains("vl:") || n.contains("llava")
                || n.contains("bakllava") || n.contains("moondream");
    }

    /**
     * 按配置选中翻译模型包。每次启动本地服务前调用一次：
     * 配置里指定的 id 不存在（比如玩家删了那个包）时回落列表第一个，不让翻译直接不可用。
     *
     * <p>视觉版（tyfy-qwen35v:*）也是正常翻译模型，和纯文本版一视同仁参与选择；
     * 选它就同时获得识图能力。
     */
    public static void init(ModConfig config) {
        setCustomDir(config == null ? "" : config.customModelPath);
        List<Pack> pool = all();
        String want = config == null || config.modelPack == null ? "" : config.modelPack.trim();
        boolean userPicked = !want.isEmpty();
        Pack pick = null;
        if (userPicked) {
            for (Pack p : pool) {
                if (p.id().equals(want)) {
                    pick = p;
                    break;
                }
            }
            if (pick == null && !pool.isEmpty()) {
                LOGGER.warn("配置的模型包 {} 不在磁盘上，改用最小的 {}", want, pool.get(0).id());
            }
        }
        if (pick == null && !pool.isEmpty()) {
            // 从没选过（或选的包失效）：用排序第一个 = 文件最小的包
            pick = pool.get(0);
        }
        active = pick;
        if (pick != null) {
            LOGGER.info("使用翻译模型包{}: {} [{}] -> {} ({} MB)",
                    userPicked && pick.id().equals(want) ? "（用户选择）" : "（默认最小）",
                    pick.label(), pick.id(), pick.zip().getFileName(),
                    Math.round(sizeMb(pick)));
        }
    }

    private static double sizeMb(Pack p) {
        try {
            return Files.size(p.zip()) / 1024.0 / 1024.0;
        } catch (Exception e) {
            return -1;
        }
    }

    /** 打开模型包 zip（解包 payload 用）。调用方负责关闭。 */
    public static ZipFile open(Pack pack) throws java.io.IOException {
        return new ZipFile(pack.zip().toFile());
    }

    /** 从 zip 里读 model.properties；读不到时返回 null（不是模型包，跳过）。 */
    private static Pack read(Path zip) {
        try (ZipFile z = new ZipFile(zip.toFile())) {
            ZipEntry e = z.getEntry(PROPS);
            if (e == null) {
                return null;
            }
            Properties props = new Properties();
            try (InputStream in = z.getInputStream(e)) {
                props.load(in);
            }
            String fallback = zip.getFileName().toString().replaceAll("\\.zip$", "");
            String name = props.getProperty("name", "").trim();
            String id = props.getProperty("id", fallback).trim();
            String label = props.getProperty("label", name.isEmpty() ? fallback : name).trim();
            return new Pack(id, name, label, zip, props);
        } catch (Exception ex) {
            LOGGER.warn("读取模型包 {} 失败: {}", zip, ex.toString());
            return null;
        }
    }
}
