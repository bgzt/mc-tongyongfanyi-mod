package com.tongyongfanyi.config;




import com.tongyongfanyi.compat.Keys;
import com.tongyongfanyi.compat.KeyEvent;
import com.tongyongfanyi.compat.FyButton;
import com.tongyongfanyi.TongyongfanyiClient;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.network.chat.Component;

/**
 * Wiki 问答设置 · 面板子页：拖拽定位、停靠角、尺寸/边距、三个快捷键、提醒开关。
 *
 * <p>从 {@link WikiQaSettingsScreen}（行为页）拆出来，避免一页塞二十多项。
 * 本页改动即时写盘；快捷键改键与选项互通。
 */
public class WikiQaPanelScreen extends BaseSettingsScreen {
    private static final int W = 300;
    private final ModConfig config;
    private final ConfigManager configManager;
    private Button hotkeyButton;
    private boolean capturing;
    private Button visionKeyButton;
    private boolean capturingVision;
    private Button itemQaKeyButton;
    private boolean capturingItemQa;

    public WikiQaPanelScreen(ModConfig config, ConfigManager configManager, Screen parent) {
        super(Component.literal(I18n.t("wikiqa.panel.title")), parent);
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

    private void row(Component text, Button.OnPress press) {
        Button b = FyButton.builder(text, btn -> {
            press.onPress(btn);
            save();
            refresh();
        }).bounds(contentX(), baseY, W, 20).build();
        addRenderableWidget(b);
        baseY += 26;
    }

    /** 点击后会切换到别的屏幕（如拖拽定位页）的行：不能 refresh，否则刚打开的页面立刻被覆盖。 */
    private void rowNoRefresh(Component text, Button.OnPress press) {
        Button b = FyButton.builder(text, press).bounds(contentX(), baseY, W, 20).build();
        addRenderableWidget(b);
        baseY += 26;
    }

    @Override
    protected void rebuild() {
        baseY = 24;
        int x = contentX();
        header(I18n.t("wikiqa.panel.title"));

        // 拖动定位：进入后鼠标拖面板到想要的位置，确定即固定
        String posDesc = config.wikiQaPosX >= 0 && config.wikiQaPosY >= 0
                ? config.wikiQaPosX + ", " + config.wikiQaPosY
                : I18n.t("wikiqa.pos.default");
        rowNoRefresh(Component.literal(state(I18n.t("wikiqa.pos.drag_button"), posDesc)), btn -> {
            if (minecraft != null) {
                minecraft.setScreen(new WikiQaPositionScreen(config, configManager,
                        new WikiQaPanelScreen(config, configManager, parentScreen())));
            }
        });

        String[] corners = {
                I18n.t("wikiqa.corner.tl"), I18n.t("wikiqa.corner.tr"),
                I18n.t("wikiqa.corner.bl"), I18n.t("wikiqa.corner.br")
        };
        int corner = config.wikiQaCorner < 0 || config.wikiQaCorner > 3 ? 1 : config.wikiQaCorner;
        row(Component.literal(state(I18n.t("wikiqa.corner"), corners[corner])), btn -> {
            config.wikiQaCorner = (config.wikiQaCorner + 1) % 4;
        });

        int[] margins = {4, 8, 16, 24};
        row(Component.literal(state(I18n.t("wikiqa.margin"), config.wikiQaMargin + " px")), btn -> {
            int i = 0;
            for (int k = 0; k < margins.length; k++) {
                if (margins[k] == config.wikiQaMargin) {
                    i = k;
                }
            }
            config.wikiQaMargin = margins[(i + 1) % margins.length];
        });

        int[] widths = {340, 420, 500, 580};
        row(Component.literal(state(I18n.t("wikiqa.width"), config.wikiQaWidth + " px")), btn -> {
            int i = 1;
            for (int k = 0; k < widths.length; k++) {
                if (widths[k] == config.wikiQaWidth) {
                    i = k;
                }
            }
            config.wikiQaWidth = widths[(i + 1) % widths.length];
        });

        String[] ratios = {"50%", "60%", "72%", "85%"};
        double[] ratioVals = {0.5, 0.6, 0.72, 0.85};
        int ri = nearestRatio(config.wikiQaHeightRatio, ratioVals);
        row(Component.literal(state(I18n.t("wikiqa.height"), ratios[ri])), btn -> {
            config.wikiQaHeightRatio = ratioVals[(ri + 1) % ratioVals.length];
        });

        String keyName = boundKeyName();
        hotkeyButton = FyButton.builder(Component.literal(state(I18n.t("wikiqa.hotkey"), keyName)), btn -> {
                    capturing = true;
                    hotkeyButton.setMessage(Component.literal(I18n.t("key.capture")));
                })
                .bounds(x, baseY, W, 20).build();
        addRenderableWidget(hotkeyButton);
        baseY += 26;

        String visionKeyName = boundVisionKeyName();
        visionKeyButton = FyButton.builder(
                Component.literal(state(I18n.t("key.tongyongfanyi.vision"), visionKeyName)), btn -> {
                    capturingVision = true;
                    visionKeyButton.setMessage(Component.literal(I18n.t("key.capture")));
                })
                .bounds(x, baseY, W, 20).build();
        addRenderableWidget(visionKeyButton);
        baseY += 26;

        String itemQaKeyName = keyName(TongyongfanyiClient.ITEM_QA_KEY_NAME);
        itemQaKeyButton = FyButton.builder(
                Component.literal(state(I18n.t("key.tongyongfanyi.item_qa"), itemQaKeyName)), btn -> {
                    capturingItemQa = true;
                    itemQaKeyButton.setMessage(Component.literal(I18n.t("key.capture")));
                })
                .bounds(x, baseY, W, 20).build();
        addRenderableWidget(itemQaKeyButton);
        baseY += 26;

        row(Component.literal(state(I18n.t("wikiqa.reminder"), yesNo(!config.wikiQaWarnDismissed))), btn -> {
            config.wikiQaWarnDismissed = !config.wikiQaWarnDismissed;
        });
    }

    private static int nearestRatio(double v, double[] vals) {
        int best = 0;
        double diff = Double.MAX_VALUE;
        for (int i = 0; i < vals.length; i++) {
            double d = Math.abs(vals[i] - v);
            if (d < diff) {
                diff = d;
                best = i;
            }
        }
        return best;
    }

    private String boundKeyName() {
        return keyName(TongyongfanyiClient.WIKI_QA_KEY_NAME);
    }

    private String boundVisionKeyName() {
        return keyName(TongyongfanyiClient.VISION_KEY_NAME);
    }

    private String keyName(String name) {
        KeyMapping mapping = Keys.get(name);
        if (mapping == null) {
            return I18n.t("key.unbound");
        }
        InputConstants.Key key = InputConstants.getKey(mapping.saveString());
        return key == null || key.equals(InputConstants.UNKNOWN)
                ? I18n.t("key.unbound") : key.getDisplayName().getString();
    }

    private void refresh() {
        rebuildInPlace();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        KeyEvent event = new KeyEvent(keyCode, scanCode, modifiers);
        if (capturing && hotkeyButton != null) {
            capturing = false;
            captureKey(TongyongfanyiClient.WIKI_QA_KEY_NAME, event);
            refresh();
            return true;
        }
        if (capturingVision && visionKeyButton != null) {
            capturingVision = false;
            captureKey(TongyongfanyiClient.VISION_KEY_NAME, event);
            refresh();
            return true;
        }
        if (capturingItemQa && itemQaKeyButton != null) {
            capturingItemQa = false;
            captureKey(TongyongfanyiClient.ITEM_QA_KEY_NAME, event);
            refresh();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void captureKey(String keyName, KeyEvent event) {
        KeyMapping mapping = Keys.get(keyName);
        if (mapping != null) {
            mapping.setKey(event.isEscape() ? InputConstants.UNKNOWN : event.asInputKey());
            KeyMapping.resetMapping();
            if (minecraft != null) {
                minecraft.options.save();
            }
        }
    }

    @Override
    protected void onDone() {
        save();
        super.onDone();
    }
}
