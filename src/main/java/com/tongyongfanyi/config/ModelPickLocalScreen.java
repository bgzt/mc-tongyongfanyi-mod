package com.tongyongfanyi.config;

import com.tongyongfanyi.local.BundledRuntime;
import com.tongyongfanyi.local.ModelPacks;
import com.tongyongfanyi.local.OllamaModels;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 「模型选择」子页面：一个可上下滚动的连续列表，分区列出
 * ① 模组目录下的模型包 zip、② 本机 Ollama 已装模型，每项标注视觉能力；点一行即选用。
 * 列表底部是独立的 OCR 选项行。
 *
 * <p>列表行是自绘的（不是一颗颗按钮），点击用 {@link #mouseClicked} 命中，
 * 滚动复用 {@link BaseSettingsScreen} 的滚轮 + 滚动条 + 越界保护。
 */
public class ModelPickLocalScreen extends BaseSettingsScreen {
    private static final int W = 440;
    private static final int ROW_H = 22;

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
            BundledRuntime.restart(config);
        }
        refresh();
    }

    private void toggleOcr() {
        // OCR = 读游戏内存文字，纯本地能力，不下载任何模型
        config.ocrEnabled = !config.ocrEnabled;
        save();
        refresh();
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

        int x = contentX();
        baseY = 20;

        // 分区①：模组目录下的模型包
        sectionPackLabel = I18n.t("modelpick.section.packs");
        sectionYs.add(baseY);
        baseY += 16;
        List<ModelPacks.Pack> packs = ModelPacks.all();
        for (ModelPacks.Pack p : packs) {
            boolean vision = ModelPacks.looksVision(p.props().getProperty("name", ""));
            rows.add(new Row(baseY, new Entry(p.id(), p.label(), vision, true)));
            baseY += ROW_H;
        }
        if (packs.isEmpty()) {
            hintY = baseY;
            baseY += ROW_H;
        }

        // 分区②：本机 Ollama 已装模型（去掉与包重复的）
        baseY += 8;
        sectionLocalLabel = I18n.t("modelpick.section.local");
        sectionYs.add(baseY);
        baseY += 16;
        List<OllamaModels.Model> ollama = ollamaCache;
        if (ollama != null) {
            for (OllamaModels.Model m : ollama) {
                boolean dup = false;
                for (ModelPacks.Pack p : packs) {
                    if (p.props().getProperty("name", "").trim().equalsIgnoreCase(m.name())) {
                        dup = true;
                        break;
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
