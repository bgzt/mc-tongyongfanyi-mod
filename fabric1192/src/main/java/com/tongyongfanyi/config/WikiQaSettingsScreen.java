package com.tongyongfanyi.config;


import com.tongyongfanyi.compat.FyButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import com.tongyongfanyi.compat.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Wiki 问答设置 · 行为子页：问答模式、AI 降级、求助优先级、OCR 范围、API 状态测试。
 *
 * <p>面板停靠/尺寸/改键已拆到 {@link WikiQaPanelScreen}。修改即时写盘。
 */
public class WikiQaSettingsScreen extends BaseSettingsScreen {
    private static final int W = 300;
    private final ModConfig config;
    private final ConfigManager configManager;
    /** API 降级状态：null=未测；空串=可用；否则为错误/未配置信息 */
    private volatile String apiTestStatus = null;
    private Button apiTestButton;
    /** 显示历史字数上限输入框 */
    private EditBox historyLimitBox;

    public WikiQaSettingsScreen(ModConfig config, ConfigManager configManager, Screen parent) {
        super(Component.literal(I18n.t("wikiqa.settings.title")), parent);
        this.config = config;
        this.configManager = configManager;
    }

    /** 本页改动即时写盘 */
    private void save() {
        configManager.save(config);
    }

    private String state(String label, String value) {
        return I18n.t("state.row", label, value);
    }

    private String yesNo(boolean on) {
        return I18n.t(on ? "state.on" : "state.off");
    }

    private void row(Component text, Button.OnPress press) {
        row(text, press, null);
    }

    /** 带悬浮提示的行 */
    private void row(Component text, Button.OnPress press, String tooltipKey) {
        FyButton.Builder builder = FyButton.builder(text, btn -> {
            press.onPress(btn);
            save();
            refresh();
        }).bounds(contentX(), baseY, W, 20);
        if (tooltipKey != null) {
            builder.tooltip(Tooltip.create(I18n.c(tooltipKey)));
        }
        addRenderableWidget(builder.build());
        baseY += 26;
    }

    /** 把输入框里的数字写回配置（离开/完成时调用）；非法值保持原样 */
    private void syncHistoryLimit() {
        if (historyLimitBox == null) {
            return;
        }
        try {
            int v = Integer.parseInt(historyLimitBox.getValue().trim());
            if (v >= 1000 && v <= 1000000) {
                config.wikiQaHistoryLimit = v;
            }
        } catch (NumberFormatException ignored) {
        }
    }

    /** 打开 API 设置页（翻译方式 → API）：本地模型模式下也要能填接口/密钥 */
    private void openApiSettings() {
        if (minecraft != null) {
            minecraft.setScreen(new BackendScreen(config, config,
                    new java.util.HashSet<>(),
                    new WikiQaSettingsScreen(config, configManager, parentScreen())));
        }
    }

    @Override
    protected void rebuild() {
        // 重建会丢弃输入框控件，先把上一轮的编辑值写回配置
        if (historyLimitBox != null) {
            syncHistoryLimit();
        }
        baseY = 24;
        int x = contentX();
        header(I18n.t("wikiqa.settings.title"));

        // 问答模式：Hypixel 辅助 / 我的世界通用
        String[] modeKeys = {"hypixel", "minecraft"};
        String curMode = "minecraft".equals(config.wikiQaMode) ? "minecraft" : "hypixel";
        row(Component.literal(state(I18n.t("wikiqa.mode.label"), I18n.t("wikiqa.mode." + curMode))), btn -> {
            int i = "minecraft".equals(curMode) ? 0 : 1;
            config.wikiQaMode = modeKeys[i];
            com.tongyongfanyi.wiki.WikiFetcher.setMode(config.wikiQaMode);
        });

        // 智能降级：本地答不上来时自动问 API 大模型（复用 API 模式的提供商/密钥/模型）
        row(Component.literal(state(I18n.t("wikiqa.api_fallback"),
                yesNo(config.wikiQaApiFallback))), btn -> {
            config.wikiQaApiFallback = !config.wikiQaApiFallback;
        });

        // 求助优先级：百科答不上来时先问 API 还是先搜网页
        String orderKey = "web".equals(config.wikiQaFallbackOrder) ? "web" : "api";
        row(Component.literal(state(I18n.t("wikiqa.fallback_order"),
                I18n.t("wikiqa.fallback." + orderKey))), btn -> {
            config.wikiQaFallbackOrder = "api".equals(orderKey) ? "web" : "api";
        });

        // OCR 读取范围：识图时扫周围多少格的实体（NPC/掉落物/展示框）
        int[] radii = {16, 24, 32, 48};
        int curRadius = config.ocrRadius;
        row(Component.literal(state(I18n.t("wikiqa.ocr_radius"), curRadius + " 格")), btn -> {
            int idx = 1;
            for (int k = 0; k < radii.length; k++) {
                if (radii[k] == curRadius) {
                    idx = k;
                }
            }
            config.ocrRadius = radii[(idx + 1) % radii.length];
        }, "wikiqa.ocr_radius.tip");

        // 输出预算：单次回答最多生成多少 token（2K/4K/8K/16K，点击循环）。
        // 思考模型先写 reasoning 再写正文，预算太小正文就没额度；默认 4K。
        int[] budgets = {2048, 4096, 8192, 16384};
        int curBudget = config.wikiQaOutputTokens;
        int budgetIdx = 1;
        for (int k = 0; k < budgets.length; k++) {
            if (budgets[k] == curBudget) {
                budgetIdx = k;
            }
        }
        final int bIdx = budgetIdx;
        row(Component.literal(state(I18n.t("wikiqa.output_budget"),
                (budgets[bIdx] / 1024) + "K")), btn -> {
            config.wikiQaOutputTokens = budgets[(bIdx + 1) % budgets.length];
        }, "wikiqa.output_budget.tip");

        // 常驻「API 设置」入口：本地模型模式下也能直接进来填接口/密钥/模型。
        // 点进去的是「翻译方式 → API」那一页，填的东西 Wiki 降级复用同一份配置。
        Button apiEntryBtn = FyButton.builder(
                        Component.literal(I18n.t("wikiqa.api.settings.entry")), btn -> openApiSettings())
                .bounds(x, baseY, W, 20)
                .tooltip(Tooltip.create(I18n.c("wikiqa.api.settings.tip")))
                .build();
        addRenderableWidget(apiEntryBtn);
        baseY += 26;

        // 未配置密钥时给出明确提示（复用「翻译方式 → API」填的提供商/密钥）
        boolean apiReady = ApiModels.isReady(config.apiBaseUrl, config.apiProtocol);
        if (!apiReady) {
            Button hintBtn = FyButton.builder(
                    Component.literal(I18n.t("wikiqa.api.notset")), btn -> openApiSettings())
                    .bounds(x, baseY, W, 20).build();
            addRenderableWidget(hintBtn);
            baseY += 26;
        } else {
            String statusText = apiTestStatus == null ? I18n.t("wikiqa.api.test")
                    : apiTestStatus.isEmpty() ? I18n.t("wikiqa.api.ok")
                    : I18n.t("wikiqa.api.fail", apiTestStatus);
            apiTestButton = FyButton.builder(Component.literal(statusText), btn -> testApi())
                    .bounds(x, baseY, W, 20).build();
            addRenderableWidget(apiTestButton);
            baseY += 26;
        }

        // 历史字数上限：问题+答案累计超过这个字数时自动删最旧的一轮（输入框，完成时生效）
        // 注意：label() 只返回 EditBox、不会注册到屏幕，必须自己 addRenderableWidget，
        // 否则玩家只看到一行说明文字、没有可输入的框（上一轮就漏了这步）。
        fieldLabels.add(new BaseSettingsScreen.LabelPos(I18n.t("wikiqa.history_limit"), baseY + 4));
        baseY += 14;
        historyLimitBox = new EditBox(font, x, baseY, W, 20,
                Component.literal(I18n.t("wikiqa.history_limit")));
        historyLimitBox.setMaxLength(7);
        historyLimitBox.setValue(String.valueOf(config.wikiQaHistoryLimit));
        addRenderableWidget(historyLimitBox);
        baseY += 20 + 6;

        // 面板相关（停靠/尺寸/改键）已拆到独立的面板子页
        Button panelBtn = FyButton.builder(
                        Component.literal(I18n.t("wikiqa.panel.entry")), btn -> {
                            if (minecraft != null) {
                                minecraft.setScreen(new WikiQaPanelScreen(
                                        config, configManager,
                                        new WikiQaSettingsScreen(config, configManager, parentScreen())));
                            }
                        })
                        .bounds(x, baseY, W, 20).build();
        addRenderableWidget(panelBtn);
        baseY += 26;
    }

    /** 后台发一个极小的 API 请求测可用性，结果写回按钮文字（不阻塞 GUI 线程） */
    private void testApi() {
        if (apiTestStatus != null && apiTestStatus.equals("…")) {
            return; // 测过了
        }
        apiTestStatus = "…";
        if (apiTestButton != null) {
            apiTestButton.setMessage(Component.literal(I18n.t("wikiqa.api.testing")));
        }
        final String base = config.apiBaseUrl;
        final String model = config.apiModel;
        final String protocol = config.apiProtocol;
        final String reasoning = config.apiReasoning;
        final int timeout = config.timeoutMs;
        new Thread(() -> {
            String result;
            try {
                com.tongyongfanyi.translate.OllamaNativeTranslator probe =
                        new com.tongyongfanyi.translate.OllamaNativeTranslator(
                                base, model, Math.min(timeout, 15000), true,
                                com.tongyongfanyi.config.ApiKeyStore.load(),
                                protocol, reasoning);
                String out = probe.chatRaw("Reply with OK only.", "ping", 0.0f, 5);
                result = (out == null || out.isBlank()) ? I18n.t("wikiqa.api.empty") : "";
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                result = msg.length() > 40 ? msg.substring(0, 40) : msg;
            }
            apiTestStatus = result;
            final String r = result;
            if (minecraft != null) {
                minecraft.execute(() -> {
                    if (apiTestButton != null) {
                        apiTestButton.setMessage(Component.literal(
                                r.isEmpty() ? I18n.t("wikiqa.api.ok")
                                        : I18n.t("wikiqa.api.fail", r)));
                    }
                });
            }
        }, "tyfy-api-test").start();
    }

    private void refresh() {
        rebuildInPlace();
    }

    @Override
    protected void onDone() {
        syncHistoryLimit();
        save();
        super.onDone();
    }

    @Override
    public void onClose() {
        syncHistoryLimit();
        save();
        super.onClose();
    }
}
