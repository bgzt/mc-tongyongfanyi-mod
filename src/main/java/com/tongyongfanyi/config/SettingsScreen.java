package com.tongyongfanyi.config;

import com.tongyongfanyi.TongyongfanyiClient;
import com.tongyongfanyi.local.BundledRuntime;
import com.tongyongfanyi.translate.TranslationManager;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 通用设置页（精简版）。
 *
 * <p>只保留最高频的几项（总开关、语言、翻译方式、模型入口）+ 一组分区入口按钮；
 * 成组的低频设置拆到子页面：翻译内容 / 快捷键与显示 / 本地引擎 / 词表与增强 /
 * 输入翻译 / Wiki 问答 / API 详细。这样主页面一屏能看完，不用再滚动找开关。
 *
 * <p><b>草稿语义</b>：控件只改一份配置副本 {@link #draft}，不写盘、不重启模型。
 * 点底部「完成」才把改过的字段写回真正的 {@link #config} 并执行必要动作；按 Esc 丢弃草稿。
 *
 * <p>改键已移到 {@link HotkeysScreen}，键位即时生效、不走草稿。本页实现
 * {@link HotkeyAwareScreen} 只是为了在切换键按下时保持接口契约（本页无录键状态）。
 */
public class SettingsScreen extends BaseSettingsScreen implements HotkeyAwareScreen {
    private static final int FIELD_W = 180;
    private static final int FIELD_H = 20;
    private static final int ROW_GAP = 26;
    private static final int HEADER_GAP = 22;

    private static final List<Integer> TIMEOUTS = List.of(5000, 10000, 20000, 30000, 60000);

    /** 深拷贝配置用 */
    private static final com.google.gson.Gson DRAFT_GSON = new com.google.gson.Gson();

    private final ModConfig config;
    private final ConfigManager configManager;
    private final TranslationManager translationManager;
    private final ModConfig draft;
    private final Set<String> dirty = new HashSet<>();

    private int col;
    private int rowY;

    public SettingsScreen(ModConfig config, ConfigManager configManager,
                          TranslationManager translationManager) {
        this(config, configManager, translationManager, null);
    }

    public SettingsScreen(ModConfig config, ConfigManager configManager,
                          TranslationManager translationManager, Screen parent) {
        this(config, configManager, translationManager, parent, null);
    }

    /** 切换界面语言重建时沿用同一份草稿，避免没提交的修改丢失 */
    private SettingsScreen(ModConfig config, ConfigManager configManager,
                           TranslationManager translationManager, Screen parent, ModConfig sharedDraft) {
        super(I18n.c("title"), parent);
        this.config = config;
        this.configManager = configManager;
        this.translationManager = translationManager;
        this.draft = sharedDraft != null ? sharedDraft
                : DRAFT_GSON.fromJson(DRAFT_GSON.toJson(config), ModConfig.class);
    }

    @Override
    protected void rebuild() {
        col = 0;
        rowY = baseY;

        // ---- 总开关 ----
        section("section.toggle");
        put(Button.builder(stateText(I18n.t("field.enabled"), draft.enabled), btn -> {
                    draft.enabled = !draft.enabled;
                    dirty.add("enabled");
                    btn.setMessage(stateText(I18n.t("field.enabled"), draft.enabled));
                })
                .bounds(0, 0, FIELD_W, FIELD_H).build());

        // ---- 语言（下拉框：25 种语言一点即选，不用反复循环按钮）----
        section("section.language");
        put(languageDropdown(I18n.c("field.source"), Languages.ids(Languages.SOURCES),
                Languages.byId(Languages.SOURCES, draft.sourceLanguage).id(),
                Languages::uiLabel,
                value -> {
                    draft.sourceLanguage = value;
                    dirty.add("sourceLanguage");
                }));
        put(languageDropdown(I18n.c("field.target"), Languages.ids(Languages.TARGETS),
                draft.targetLanguage,
                Languages::displayTarget,
                value -> {
                    draft.targetLanguage = value;
                    dirty.add("targetLanguage");
                }));
        put(languageDropdown(I18n.c("field.ui_language"), I18n.UI_LANGUAGES,
                I18n.UI_LANGUAGES.contains(draft.uiLanguage) ? draft.uiLanguage : "auto",
                I18n::uiName,
                value -> {
                    draft.uiLanguage = value;
                    dirty.add("uiLanguage");
                    // 界面语言即时预览：改全局文案并原地重建本页（不 setScreen，避免闪屏），
                    // 配置值仍等「完成」写盘
                    I18n.setUiLanguage(value);
                    rebuildInPlace();
                }));

        // ---- 翻译方式 ----
        section("section.backend");
        put(backendModeButton(FIELD_H));
        if ("api".equalsIgnoreCase(draft.translateBackend)) {
            put(Button.builder(backendEntryLabel(), btn -> {
                        if (minecraft != null) {
                            minecraft.gui.setScreen(new BackendScreen(config, draft, dirty, this));
                        }
                    })
                    .bounds(0, 0, FIELD_W, FIELD_H).build());
        }
        List<Integer> timeoutOptions = withCurrent(TIMEOUTS, draft.timeoutMs);
        put(CycleButton.<Integer>builder(
                        value -> Component.literal(I18n.t("unit.seconds", value / 1000)),
                        draft.timeoutMs)
                .withValues(timeoutOptions)
                .create(0, 0, FIELD_W, FIELD_H, I18n.c("field.timeout"),
                        (btn, value) -> {
                            draft.timeoutMs = value;
                            dirty.add("timeoutMs");
                        }));

        // ---- 模型选择（仅本地）----
        if (!"api".equalsIgnoreCase(draft.translateBackend)) {
            section("section.model_pack");
            put(Button.builder(Component.literal(I18n.t("modelpick.entry")), btn -> {
                        if (minecraft != null) {
                            minecraft.gui.setScreen(new ModelPickLocalScreen(config, configManager, this));
                        }
                    })
                    .bounds(0, 0, FIELD_W, FIELD_H).build());
        }

        // ---- 分区入口 ----
        section("section.pages");
        put(entry("button.scope", () -> new ScopeScreen(draft, dirty, this)));
        put(entry("button.hotkeys", () -> new HotkeysScreen(config, configManager, translationManager, this)));
        put(entry("button.engine", () -> new EngineScreen(draft, dirty, this)));
        put(entry("button.glossary", () -> new GlossaryEnhanceScreen(config, configManager, translationManager, this)));
        put(entry("button.input_settings", () -> new InputTranslateScreen(config, configManager, this)));
        put(entry("button.wiki_qa_settings", () -> new WikiQaSettingsScreen(config, configManager, this)));
        put(Button.builder(Component.literal(I18n.t("button.clear")), btn -> {
                    if (translationManager != null) {
                        translationManager.clearCache();
                        if (minecraft != null && minecraft.player != null) {
                            minecraft.player.sendSystemMessage(Component.literal(I18n.t("msg.cleared")));
                        }
                    }
                })
                .bounds(0, 0, FIELD_W, FIELD_H).build());

        baseY = rowY + (col == 0 ? 0 : ROW_GAP);
    }

    private Button entry(String key, java.util.function.Supplier<Screen> target) {
        return Button.builder(I18n.c(key), btn -> {
            if (minecraft != null) {
                minecraft.gui.setScreen(target.get());
            }
        }).bounds(0, 0, FIELD_W, FIELD_H).build();
    }

    private void section(String key) {
        if (col != 0) {
            col = 0;
            rowY += ROW_GAP;
        }
        sectionHeaders.add(new LabelPos(I18n.t(key), rowY + 4));
        rowY += HEADER_GAP;
    }

    private <T extends AbstractWidget> T put(T w) {
        w.setX(columnX(col));
        w.setY(rowY);
        addRenderableWidget(w);
        if (++col >= columns()) {
            col = 0;
            rowY += ROW_GAP;
        }
        return w;
    }

    /** 语言下拉框：值 id + 对应的显示名，当前值找不到时回退到第一项 */
    private DropdownWidget<String> languageDropdown(Component label, List<String> values,
                                                     String current,
                                                     java.util.function.Function<String, String> display,
                                                     java.util.function.Consumer<String> onChange) {
        List<String> labels = new java.util.ArrayList<>(values.size());
        for (String v : values) {
            labels.add(display.apply(v));
        }
        int selected = values.indexOf(current);
        if (selected < 0) {
            selected = 0;
        }
        DropdownWidget<String> dropdown = new DropdownWidget<>(0, 0, FIELD_W, FIELD_H,
                Component.literal(labels.get(selected)), values, labels, selected, onChange, this);
        // 按钮上直接写"源语言: 自动检测 / 目标语言: 简体中文 / 界面语言: …"，不必悬停才知是哪个框
        dropdown.setButtonPrefix(label.getString() + ": ");
        dropdown.setTooltip(Tooltip.create(label));
        return dropdown;
    }

    private CycleButton<String> backendModeButton(int h) {
        CycleButton<String> btn = CycleButton.<String>builder(
                        value -> Component.literal(I18n.t("option.backend." + value)),
                        "api".equalsIgnoreCase(draft.translateBackend) ? "api" : "local")
                .withValues(List.of("local", "api"))
                .withTooltip(v -> Tooltip.create(I18n.c("tip.backend_mode")))
                .create(0, 0, FIELD_W, h, I18n.c("field.backend"),
                        (b, value) -> {
                            draft.translateBackend = value;
                            dirty.add("translateBackend");
                            rebuildInPlace();
                        });
        return btn;
    }

    private Component backendEntryLabel() {
        String m = draft.apiModel == null || draft.apiModel.isBlank()
                ? I18n.t("option.backend.api") : draft.apiModel;
        return Component.literal(I18n.t("button.backend_entry_api", m));
    }

    private static List<Integer> withCurrent(List<Integer> presets, int current) {
        if (presets.contains(current)) {
            return presets;
        }
        List<Integer> values = new java.util.ArrayList<>(presets);
        values.add(current);
        values.sort(Integer::compareTo);
        return values;
    }

    // ---- 草稿提交 ----

    @Override
    protected void onDone() {
        commit();
        super.onClose();
    }

    @Override
    public void onClose() {
        if (dirty.contains("uiLanguage")) {
            I18n.setUiLanguage(config.uiLanguage);
        }
        super.onClose();
    }

    private void commit() {
        boolean switchChanged = dirty.contains("enabled");
        for (String field : dirty) {
            copyField(field);
        }
        configManager.save(config);

        if (switchChanged) {
            TongyongfanyiClient.setEnabled(draft.enabled);
        }
        boolean needReload = dirty.contains("sourceLanguage") || dirty.contains("targetLanguage")
                || dirty.contains("timeoutMs") || dirty.contains("translateSingleWords")
                || dirty.contains("translateBackend") || dirty.contains("apiProvider")
                || dirty.contains("apiProtocol") || dirty.contains("apiBaseUrl")
                || dirty.contains("apiModel") || dirty.contains("apiReasoning")
                || dirty.contains("localThinking") || dirty.contains("localVisionThinking");
        if (needReload && translationManager != null) {
            applyLanguageChange();
        }
        if (dirty.contains("modelPack") && translationManager != null) {
            // 换了模型包：翻译器里绑定的模型名必须跟着换，否则请求仍发往旧模型
            com.tongyongfanyi.local.ModelPacks.init(config);
            BundledRuntime.invalidateModelProps();
            translationManager.reload();
        }
        if ((dirty.contains("translationThreads") || dirty.contains("apiThreads")
                || dirty.contains("translateBackend")) && translationManager != null) {
            translationManager.applyThreadCounts();
        }
        if (dirty.contains("idleReleaseMinutes")) {
            BundledRuntime.setIdleReleaseMinutes(config.idleReleaseMinutes);
        }
        if (dirty.contains("uiLanguage")) {
            I18n.setUiLanguage(draft.uiLanguage);
        }
        boolean needServiceRestart = dirty.contains("device") || dirty.contains("translationThreads")
                || dirty.contains("modelPack") || dirty.contains("translateBackend")
                || dirty.contains("runtimeMode") || dirty.contains("localNumCtx")
                || dirty.contains("localCpuThreads");
        if (needServiceRestart && !switchChanged && config.enabled) {
            BundledRuntime.restart(config);
        }
    }

    private void applyLanguageChange() {
        if (translationManager != null) {
            translationManager.setConfig(config);
            translationManager.reload();
        }
    }

    private void copyField(String name) {
        switch (name) {
            case "enabled" -> { /* setEnabled 处理 */ }
            case "sourceLanguage" -> config.sourceLanguage = draft.sourceLanguage;
            case "targetLanguage" -> config.targetLanguage = draft.targetLanguage;
            case "uiLanguage" -> config.uiLanguage = draft.uiLanguage;
            case "translateBackend" -> {
                config.translateBackend = draft.translateBackend;
                com.tongyongfanyi.translate.TranslationManager.clearAuthFailure();
            }
            case "timeoutMs" -> config.timeoutMs = draft.timeoutMs;
            case "smartTranslate" -> config.smartTranslate = draft.smartTranslate;
            case "translateGameMessages" -> config.translateGameMessages = draft.translateGameMessages;
            case "translateChatMessages" -> config.translateChatMessages = draft.translateChatMessages;
            case "translateItemTooltips" -> config.translateItemTooltips = draft.translateItemTooltips;
            case "keepSpeakerNames" -> config.keepSpeakerNames = draft.keepSpeakerNames;
            case "translateSingleWords" -> config.translateSingleWords = draft.translateSingleWords;
            case "translateScreenText" -> config.translateScreenText = draft.translateScreenText;
            case "translateSignText" -> config.translateSignText = draft.translateSignText;
            case "translateBookText" -> config.translateBookText = draft.translateBookText;
            case "mergeWholeLine" -> config.mergeWholeLine = draft.mergeWholeLine;
            case "minLength" -> config.minLength = draft.minLength;
            case "skipIfContainsChinese" -> config.skipIfContainsChinese = draft.skipIfContainsChinese;
            case "runtimeMode" -> config.runtimeMode = draft.runtimeMode;
            case "device" -> config.device = draft.device;
            case "translationThreads" -> config.translationThreads = draft.translationThreads;
            case "localCpuThreads" -> config.localCpuThreads = draft.localCpuThreads;
            case "localThinking" -> config.localThinking = draft.localThinking;
            case "localVisionThinking" -> config.localVisionThinking = draft.localVisionThinking;
            case "idleReleaseMinutes" -> config.idleReleaseMinutes = draft.idleReleaseMinutes;
            case "localNumCtx" -> config.localNumCtx = draft.localNumCtx;
            // API 字段由 BackendScreen 共享草稿，这里只写回、动作在 needReload 里统一处理
            case "apiProvider" -> config.apiProvider = draft.apiProvider;
            case "apiProtocol" -> config.apiProtocol = draft.apiProtocol;
            case "apiBaseUrl" -> config.apiBaseUrl = draft.apiBaseUrl;
            case "apiModel" -> config.apiModel = draft.apiModel;
            case "apiReasoning" -> config.apiReasoning = draft.apiReasoning;
            case "apiThreads" -> config.apiThreads = draft.apiThreads;
            case "modelPack" -> config.modelPack = draft.modelPack;
            default -> { }
        }
    }

    // ---- HotkeyAwareScreen：主页面没有录键状态 ----

    @Override
    public boolean isCapturingKey() {
        return false;
    }

    @Override
    public void syncShowOriginalFromHotkey(boolean showingOriginal) {
        // 主页面已不含「显示原文」按钮，无需同步
    }

    @Override
    protected void extractFooter(GuiGraphicsExtractor graphics, int x) {
        super.extractFooter(graphics, x);
        graphics.text(font, BundledRuntime.statusLine(), columnX(0), height - 58, 0xFFFFFFFF);
    }
}
