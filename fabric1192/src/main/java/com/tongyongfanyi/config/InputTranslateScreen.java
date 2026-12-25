package com.tongyongfanyi.config;




import com.tongyongfanyi.compat.Keys;
import com.tongyongfanyi.compat.KeyEvent;
import com.tongyongfanyi.compat.FyButton;
import com.tongyongfanyi.TongyongfanyiClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.KeyMapping;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.network.chat.Component;

import java.util.List;

/** 「输入翻译」功能的独立设置子页面：所有修改即时写盘，不点完成也不会丢 */
public class InputTranslateScreen extends BaseSettingsScreen {
    private static final int W = 300;
    private final ModConfig config;
    private final ConfigManager configManager;
    private Button hotkeyButton;
    private boolean capturing;

    public InputTranslateScreen(ModConfig config, ConfigManager configManager, Screen parent) {
        super(Component.literal(I18n.t("input.title")), parent);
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

    @Override
    protected void rebuild() {
        baseY = 24;
        int x = contentX();
        header(I18n.t("section.input_translate"));
        baseY += 4;
        row(Component.literal(state(I18n.t("input.enable"), yesNo(config.inputTranslateEnabled))),
                btn -> config.inputTranslateEnabled = !config.inputTranslateEnabled);

        String keyName = boundKeyName();
        hotkeyButton = FyButton.builder(Component.literal(state(I18n.t("input.hotkey"), keyName)), btn -> {
                    capturing = true;
                    hotkeyButton.setMessage(Component.literal(I18n.t("key.capture")));
                })
                .bounds(x, baseY, W, 20).build();
        addRenderableWidget(hotkeyButton);
        baseY += 26;

        row(Component.literal(state(I18n.t("input.source"), langLabel(config.inputTranslateSource, true))),
                btn -> {
                    List<Languages.Lang> list = Languages.SOURCES;
                    int i = indexOf(list, config.inputTranslateSource);
                    config.inputTranslateSource = list.get((i + 1) % list.size()).id();
                });
        row(Component.literal(state(I18n.t("input.target"), langLabel(config.inputTranslateTarget, false))),
                btn -> {
                    List<Languages.Lang> list = Languages.TARGETS;
                    int i = indexOf(list, config.inputTranslateTarget);
                    config.inputTranslateTarget = list.get((i + 1) % list.size()).id();
                });
        row(Component.literal(state(I18n.t("input.glossary"), yesNo(config.inputTranslateGlossary))),
                btn -> config.inputTranslateGlossary = !config.inputTranslateGlossary);
        row(Component.literal(state(I18n.t("input.preview"), yesNo(config.inputTranslatePreview))),
                btn -> config.inputTranslatePreview = !config.inputTranslatePreview);
        row(Component.literal(state(I18n.t("input.position"),
                I18n.t(config.inputTranslateAbove ? "input.above" : "input.below"))),
                btn -> config.inputTranslateAbove = !config.inputTranslateAbove);

        int[] gaps = {4, 8, 12, 16};
        row(Component.literal(state(I18n.t("input.gap"), config.inputTranslateGap + " px")),
                btn -> {
                    int i = 0;
                    for (int k = 0; k < gaps.length; k++) {
                        if (gaps[k] == config.inputTranslateGap) {
                            i = k;
                        }
                    }
                    config.inputTranslateGap = gaps[(i + 1) % gaps.length];
                });

        int[] waits = {1000, 2000, 3000, 5000, 8000};
        row(Component.literal(state(I18n.t("input.wait"), config.inputTranslateWaitMs + " ms")),
                btn -> {
                    int i = 2;
                    for (int k = 0; k < waits.length; k++) {
                        if (waits[k] == config.inputTranslateWaitMs) {
                            i = k;
                        }
                    }
                    config.inputTranslateWaitMs = waits[(i + 1) % waits.length];
                });
    }

    private static int indexOf(List<Languages.Lang> list, String id) {
        String resolved = Languages.resolveTarget(id);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(resolved)) {
                return i;
            }
        }
        return 0;
    }

    private static String langLabel(String id, boolean source) {
        List<Languages.Lang> list = source ? Languages.SOURCES : Languages.TARGETS;
        String resolved = Languages.resolveTarget(id);
        for (Languages.Lang l : list) {
            if (l.id().equals(resolved)) {
                return l.label();
            }
        }
        return id;
    }

    private String boundKeyName() {
        KeyMapping mapping = Keys.get(TongyongfanyiClient.INPUT_TOGGLE_KEY_NAME);
        if (mapping == null) {
            return I18n.t("key.unbound");
        }
        InputConstants.Key key = InputConstants.getKey(mapping.saveString());
        return key == null || key.equals(InputConstants.UNKNOWN)
                ? I18n.t("key.unbound") : key.getDisplayName().getString();
    }

    /** 原地重建本页控件：只更新按钮文字，不 setScreen（避免整屏闪一下） */
    private void refresh() {
        rebuildInPlace();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        KeyEvent event = new KeyEvent(keyCode, scanCode, modifiers);
        if (capturing && hotkeyButton != null) {
            capturing = false;
            KeyMapping mapping = Keys.get(TongyongfanyiClient.INPUT_TOGGLE_KEY_NAME);
            if (mapping != null) {
                mapping.setKey(event.isEscape() ? InputConstants.UNKNOWN : event.asInputKey());
                KeyMapping.resetMapping();
                if (minecraft != null) {
                    minecraft.options.save();
                }
            }
            refresh();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    protected void onDone() {
        save();
        super.onDone();
    }
}
