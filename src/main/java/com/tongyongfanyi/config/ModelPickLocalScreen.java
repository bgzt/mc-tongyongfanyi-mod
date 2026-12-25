package com.tongyongfanyi.config;

import com.tongyongfanyi.local.BundledRuntime;
import com.tongyongfanyi.local.ModelPacks;
import com.tongyongfanyi.local.OllamaModels;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 「模型选择」子页面：一个可上下滚动的连续列表，分区列出
 * ① 模组目录下的模型包 zip、② 本机 Ollama 已装模型、③ 自定义路径（玩家自己选的文件夹，
 * 里面放模型包 zip 或 Ollama 能识别的模型目录都行），每项标注视觉能力；点一行即选用。
 * 列表底部是独立的 OCR 选项行。
 *
 * <p>列表行是自绘的（不是一颗颗按钮），点击用 {@link #mouseClicked} 命中，
 * 滚动复用 {@link BaseSettingsScreen} 的滚轮 + 滚动条 + 越界保护。
 */
public class ModelPickLocalScreen extends BaseSettingsScreen {
    private static final int W = 440;
    private static final int ROW_H = 22;
    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("tongyongfanyi-client");

    private final ModConfig config;
    private final ConfigManager configManager;

    private record Entry(String id, String label, boolean vision, boolean isPack) {
    }

    /** 一个可点击行：存未滚动的 y，点击/绘制都减 scrollOffset */
    private record Row(int y, Entry entry) {
    }

    /** Ollama 模型异步加载缓存（10 秒），null=还没加载过 */
    private static volatile List<OllamaModels.Model> ollamaCache;
    private static volatile long ollamaAt;

    private final List<Row> rows = new ArrayList<>();
    private final List<Integer> sectionYs = new ArrayList<>();
    private String sectionPackLabel = "";
    private String sectionLocalLabel = "";
    private String sectionCustomLabel = "";
    private int customSectionY = -1;
    private int customPathY = -1;
    private int customHintY = -1;
    private int ocrRowY = -1;
    private int statusY = -1;
    private int hintY = -1;

    public ModelPickLocalScreen(ModConfig config, ConfigManager configManager, Screen parent) {
        super(Component.literal(I18n.t("modelpick.title")), parent);
        this.config = config;
        this.configManager = configManager;
    }

    private void save() {
        configManager.save(config);
    }

    private String state(String label, String value) {
        return I18n.t("state.row", label, value);
    }

    private String yesNo(boolean on) {
        return I18n.t(on ? "state.on" : "state.off");
    }

    /** 单行是否完整落在可视区（让出底部完成按钮区，避免 fill 越界） */
    private boolean rowVisible(int y) {
        return y >= 0 && y + ROW_H <= height - 36;
    }

    /** 文字行是否在可视区 */
    private boolean onScreen(int y) {
        return y >= 0 && y + 9 <= height - 36;
    }

    private boolean usingPack() {
        return config.activeModel == null || config.activeModel.isBlank();
    }

    private boolean selectedVision() {
        if (!usingPack()) {
            return ModelPacks.looksVision(config.activeModel);
        }
        String want = config.modelPack == null ? "" : config.modelPack.trim();
        for (ModelPacks.Pack p : ModelPacks.all()) {
            if (p.id().equals(want)) {
                return ModelPacks.looksVision(p.props().getProperty("name", ""));
            }
        }
        return false;
    }

    private String currentId() {
        return usingPack()
                ? (config.modelPack == null ? "" : config.modelPack.trim())
                : config.activeModel.trim();
    }

    private void pick(Entry e) {
        if (e.isPack()) {
            config.modelPack = e.id();
            config.activeModel = "";
        } else {
            config.activeModel = e.id();
        }
        save();
        if (config.enabled && !"api".equalsIgnoreCase(config.translateBackend)) {
            // 先把当前选中包定下来再重建翻译器：否则翻译器仍绑着旧模型名
            // （选了视觉包，实际请求的还是上一个包/最小的纯文本包）。
            ModelPacks.init(config);
            BundledRuntime.restart(config);
            com.tongyongfanyi.TongyongfanyiClient mod = com.tongyongfanyi.TongyongfanyiClient.getInstance();
            if (mod != null && mod.getTranslationManager() != null) {
                mod.getTranslationManager().reload();
            }
        }
        refresh();
    }

    private void toggleOcr() {
        // OCR = 读游戏内存文字，纯本地能力，不下载任何模型
        config.ocrEnabled = !config.ocrEnabled;
        save();
        refresh();
    }

    /** 选完/清除自定义目录后：保存配置、让模型包扫描立即生效、重建列表 */
    private void applyCustomPath(String path) {
        config.customModelPath = path == null ? "" : path.trim();
        save();
        ModelPacks.setCustomDir(config.customModelPath);
        refresh();
    }

    /**
     * 弹出系统目录选择器。
     *
     * <p>不能用 Swing/AWT：{@code net.minecraft.client.main.Main} 启动时把
     * {@code java.awt.headless} 强制设成了 {@code true}，{@code JFileChooser} 一调用就抛
     * {@code HeadlessException}（1.19.2 日志实测），点按钮看起来完全没反应。
     * 改用 MC 本来就带的 LWJGL tinyfd 原生对话框；它是阻塞调用，放后台线程，
     * 选完再回客户端线程应用。
     */
    private void openFolderChooser() {
        String cur = config.customModelPath == null ? "" : config.customModelPath.trim();
        Thread t = new Thread(() -> {
            String picked;
            try {
                // 26.x 开发编译类路径里 Loom 不再暴露 lwjgl-tinyfd，用反射调；
                // 正式游戏的本体依赖里自带它（26.2 的 version json 有 lwjgl-tinyfd:3.4.1）。
                Class<?> tf = Class.forName("org.lwjgl.util.tinyfd.TinyFileDialogs");
                picked = (String) tf.getMethod("tinyfd_selectFolderDialog",
                        CharSequence.class, CharSequence.class)
                        .invoke(null, I18n.t("modelpick.custom.dialog"), cur.isEmpty() ? null : cur);
            } catch (Throwable e) {
                LOGGER.warn("打开文件夹选择器失败: {}", e.toString());
                return;
            }
            if (picked == null || picked.isBlank()) {
                return;   // 玩家取消
            }
            final String path = picked;
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc != null) {
                mc.execute(() -> applyCustomPath(path));
            }
        }, "tongyongfanyi-folder-chooser");
        t.setDaemon(true);
        t.start();
    }

    /** 这个模型包是不是放在自定义目录里的（自定义目录恰好是 mods/配置目录时仍算默认区） */
    private static boolean fromCustomDir(ModelPacks.Pack p, Path customRoot) {
        if (customRoot == null || p == null) {
            return false;
        }
        try {
            Path abs = p.zip().toAbsolutePath().normalize();
            if (!abs.startsWith(customRoot)) {
                return false;
            }
            Path game = net.fabricmc.loader.api.FabricLoader.getInstance()
                    .getGameDir().toAbsolutePath().normalize();
            if (abs.startsWith(game.resolve("mods"))
                    || abs.startsWith(game.resolve("config").resolve("tongyongfanyi").resolve("model-packs"))) {
                return false;
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 该模型名是否已在自定义区里有同名条目（避免「本地已装模型」与「自定义路径」重复显示） */
    private static boolean inCustom(String name, List<OllamaModels.Model> customOllama,
                                    List<ModelPacks.Pack> customPacks) {
        for (OllamaModels.Model m : customOllama) {
            if (m.name().equalsIgnoreCase(name)) {
                return true;
            }
        }
        for (ModelPacks.Pack p : customPacks) {
            if (p.props().getProperty("name", "").trim().equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void rebuild() {
        // rebuild() 会被多次调用（异步模型加载完成、每次点选/切 OCR 后的 refresh）。
        // rows / sectionYs 是成员列表，必须先清空再重建，否则旧行旧标题反复累加，
        // 画在同一坐标上就出现文字重叠（本机模型区叠着「模组模型包」标题）。
        rows.clear();
        sectionYs.clear();
        hintY = -1;
        statusY = -1;
        ocrRowY = -1;
        customSectionY = -1;
        customPathY = -1;
        customHintY = -1;

        int x = contentX();
        baseY = 20;

        // 自定义目录先解析：自定义区要列它里面的模型包与 Ollama 模型，前两个分区要排重
        String customPathRaw = config.customModelPath == null ? "" : config.customModelPath.trim();
        ModelPacks.setCustomDir(customPathRaw);
        Path customRoot = ModelPacks.customDir();
        List<ModelPacks.Pack> customPacks = new ArrayList<>();
        List<ModelPacks.Pack> packs = new ArrayList<>();
        for (ModelPacks.Pack p : ModelPacks.all()) {
            if (fromCustomDir(p, customRoot)) {
                customPacks.add(p);
            } else {
                packs.add(p);
            }
        }
        List<OllamaModels.Model> customOllama = customRoot == null
                ? List.of() : OllamaModels.listFromDir(customRoot);

        // 分区①：模组目录下的模型包
        sectionPackLabel = I18n.t("modelpick.section.packs");
        sectionYs.add(baseY);
        baseY += 16;
        for (ModelPacks.Pack p : packs) {
            boolean vision = ModelPacks.looksVision(p.props().getProperty("name", ""));
            rows.add(new Row(baseY, new Entry(p.id(), p.label(), vision, true)));
            baseY += ROW_H;
        }
        if (packs.isEmpty()) {
            hintY = baseY;
            baseY += ROW_H;
        }

        // 分区②：本机 Ollama 已装模型（去掉与包重复的、以及与自定义区重复的）
        baseY += 8;
        sectionLocalLabel = I18n.t("modelpick.section.local");
        sectionYs.add(baseY);
        baseY += 16;
        List<OllamaModels.Model> ollama = ollamaCache;
        if (ollama != null) {
            for (OllamaModels.Model m : ollama) {
                boolean dup = inCustom(m.name(), customOllama, customPacks);
                if (!dup) {
                    for (ModelPacks.Pack p : packs) {
                        if (p.props().getProperty("name", "").trim().equalsIgnoreCase(m.name())) {
                            dup = true;
                            break;
                        }
                    }
                }
                if (!dup) {
                    rows.add(new Row(baseY, new Entry(m.name(), m.name(),
                            ModelPacks.looksVision(m.name()), false)));
                    baseY += ROW_H;
                }
            }
        }
        // 加载中/没有 的占位提示
        if (ollama == null || ollama.isEmpty()) {
            hintY = baseY;
            baseY += ROW_H;
        }

        // 分区③：自定义路径（玩家自己选的文件夹：模型包 zip 或 Ollama 模型目录）
        baseY += 8;
        sectionCustomLabel = I18n.t("modelpick.section.custom");
        customSectionY = baseY;
        baseY += 16;
        customPathY = baseY;
        baseY += 14;
        // 选择文件夹 / 清除（真实按钮，随滚动一起移动；离开可视区自动隐藏）
        addRenderableWidget(Button.builder(Component.literal(I18n.t("modelpick.custom.choose")),
                        b -> openFolderChooser())
                .bounds(x, baseY, 116, 20).build());
        if (!customPathRaw.isEmpty()) {
            addRenderableWidget(Button.builder(Component.literal(I18n.t("modelpick.custom.clear")),
                            b -> applyCustomPath(""))
                    .bounds(x + 122, baseY, 64, 20).build());
        }
        baseY += 26;
        // 自定义区发现的内容：先模型包，再 Ollama 模型
        for (ModelPacks.Pack p : customPacks) {
            boolean vision = ModelPacks.looksVision(p.props().getProperty("name", ""));
            rows.add(new Row(baseY, new Entry(p.id(), p.label(), vision, true)));
            baseY += ROW_H;
        }
        for (OllamaModels.Model m : customOllama) {
            rows.add(new Row(baseY, new Entry(m.name(), m.name(),
                    ModelPacks.looksVision(m.name()), false)));
            baseY += ROW_H;
        }
        // 只有已经选了文件夹、但里面找不到可用模型时才提示；没选时路径行已经有说明
        if (!customPathRaw.isEmpty() && customPacks.isEmpty() && customOllama.isEmpty()) {
            customHintY = baseY;
            baseY += ROW_H;
        }

        // 状态行
        baseY += 8;
        statusY = baseY;
        baseY += 22;

        // OCR 选项行（自绘，非按钮）
        ocrRowY = baseY;
        baseY += ROW_H + 4;

        // OCR 说明
        baseY += 2;

        loadOllamaAsync(() -> {
            if (minecraft != null) {
                minecraft.execute(this::refresh);
            }
        });
    }

    /** 后台拉取；只有真正发起网络加载才回调刷新，避免重建死循环 */
    private static void loadOllamaAsync(Runnable onLoaded) {
        long now = System.currentTimeMillis();
        if (ollamaCache != null && now - ollamaAt < 10_000L) {
            return;
        }
        Thread t = new Thread(() -> {
            ollamaCache = OllamaModels.list();
            ollamaAt = System.currentTimeMillis();
            onLoaded.run();
        }, "tongyongfanyi-ollama-models");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int x = contentX();
        String cur = currentId();

        for (int sy : sectionYs) {
            int y = sy - scrollOffset;
            if (onScreen(y)) {
                graphics.text(font, sy == sectionYs.get(0) ? sectionPackLabel : sectionLocalLabel,
                        x, y, 0xFFFFFFA0);
            }
        }
        // 分区③标题、当前路径、空提示
        if (customSectionY >= 0) {
            int y = customSectionY - scrollOffset;
            if (onScreen(y)) {
                graphics.text(font, sectionCustomLabel, x, y, 0xFFFFFFA0);
            }
        }
        if (customPathY >= 0) {
            int y = customPathY - scrollOffset;
            if (onScreen(y)) {
                String cp = config.customModelPath == null ? "" : config.customModelPath.trim();
                String txt = cp.isEmpty() ? I18n.t("modelpick.custom.none")
                        : I18n.t("modelpick.custom.current", cp);
                graphics.text(font, font.plainSubstrByWidth(txt, W - 4), x, y + 3,
                        cp.isEmpty() ? 0xFF808080 : 0xFFDDDDDD);
            }
        }
        if (customHintY >= 0) {
            int y = customHintY - scrollOffset;
            if (onScreen(y)) {
                graphics.text(font, I18n.t("modelpick.custom.empty"), x, y + 3, 0xFF808080);
            }
        }

        boolean vision = selectedVision();
        for (Row row : rows) {
            int y = row.y() - scrollOffset;
            if (!rowVisible(y)) {
                continue;
            }
            Entry e = row.entry();
            boolean selected = e.id().equals(cur);
            int textColor = selected ? 0xFF8FD0FF : 0xFFEFEFEF;
            if (selected) {
                graphics.fill(x - 4, y - 2, x + W, y + ROW_H - 3, 0x40FFFFFF);
            }
            String tag = I18n.t(e.vision() ? "modelpick.tag.vision" : "modelpick.tag.text");
            String label = (selected ? "✔ " : "  ") + e.label();
            graphics.text(font, label, x, y + 3, textColor);
            // 右端视觉徽章
            int tagX = x + W - font.width(tag) - 6;
            graphics.text(font, tag, tagX, y + 3,
                    e.vision() ? 0xFF7FE0A0 : 0xFFB0B0B0);
        }

        // 加载/空列表提示
        if (hintY >= 0) {
            int y = hintY - scrollOffset;
            if (onScreen(y)) {
                String hint = ollamaCache == null
                        ? I18n.t("modelpick.loading") : I18n.t("modelpick.empty");
                graphics.text(font, hint, x, y + 3, 0xFF808080);
            }
        }

        // 状态行
        if (statusY >= 0) {
            int y = statusY - scrollOffset;
            if (onScreen(y)) {
                String text = vision ? I18n.t("modelpick.status.vision")
                        : config.ocrEnabled ? I18n.t("modelpick.status.ocr_on")
                        : I18n.t("modelpick.status.need_ocr");
                graphics.text(font, text, x, y + 3, 0xFFAAAAAA);
            }
        }

        // OCR 选项行
        if (ocrRowY >= 0) {
            int y = ocrRowY - scrollOffset;
            if (rowVisible(y)) {
                graphics.fill(x - 4, y - 2, x + W, y + ROW_H - 3, 0x20FFFFFF);
                String text = state(I18n.t("modelpick.ocr"), yesNo(config.ocrEnabled));
                graphics.text(font, text, x, y + 3, 0xFFEFEFEF);
            }
        }
    }

    /** 点击命中列表行 / OCR 行 */
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int x = contentX();
        double mx = event.x();
        double my = event.y() + scrollOffset;
        if (mx >= x - 4 && mx <= x + W) {
            for (Row row : rows) {
                if (my >= row.y() - 2 && my < row.y() + ROW_H - 3) {
                    pick(row.entry());
                    return true;
                }
            }
            if (ocrRowY >= 0 && my >= ocrRowY - 2 && my < ocrRowY + ROW_H - 3) {
                toggleOcr();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    private void refresh() {
        rebuildInPlace();
    }
}
