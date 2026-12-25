package com.tongyongfanyi.config;







import com.tongyongfanyi.compat.Keys;
import com.tongyongfanyi.compat.Tooltip;
import com.tongyongfanyi.compat.Gfx;
import com.tongyongfanyi.compat.KeyEvent;
import com.tongyongfanyi.compat.MouseButtonEvent;
import com.tongyongfanyi.compat.FyButton;
import com.mojang.blaze3d.platform.InputConstants;
import com.tongyongfanyi.TongyongfanyiClient;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 「快捷键与显示」子页：改键 + 显示原文/HUD。
 *
 * <p>从主设置页拆出来的原因：改键有 3 组按钮（显示/恢复各一 = 6 个），
 * 和翻译开关混在一起让主页面很长。
 *
 * <p><b>键位即时生效、不走草稿</b>（和原版按键绑定页一致）：录到就 setKey +
 * resetMapping + options.save，按 Esc 离开也不会丢。为此实现 {@link HotkeyAwareScreen}
 * 让客户端的全局快捷键联动仍能识别本页。
 */
public class HotkeysScreen extends BaseSettingsScreen implements HotkeyAwareScreen {
    private static final int W = 180;
    private static final int H = 20;
    private static final int ROW_GAP = 26;

    private static final String TOGGLE_KEY_NAME = TongyongfanyiClient.TOGGLE_KEY_NAME;
    private static final String RESCAN_KEY_NAME = TongyongfanyiClient.RESCAN_KEY_NAME;
    private static final String FORCE_KEY_NAME = TongyongfanyiClient.FORCE_KEY_NAME;
    private static final String ITEM_QA_KEY_NAME = TongyongfanyiClient.ITEM_QA_KEY_NAME;
    private static final String COPY_TOOLTIP_KEY_NAME = TongyongfanyiClient.COPY_TOOLTIP_KEY_NAME;
    /** 按钮上显示的短名：三组按钮各占两行（改键/恢复默认），长说明塞进 tooltip，
     *  否则"强制重译键（不管是否已翻译）"会在两个按钮里各出现一遍、又挤到显示不全。 */
    private static final Map<String, String> KEY_LABELS = new LinkedHashMap<>();
    private static final Map<String, String> KEY_TIPS = new LinkedHashMap<>();
    static {
        KEY_LABELS.put(TOGGLE_KEY_NAME, "key.short.toggle");
        KEY_LABELS.put(RESCAN_KEY_NAME, "key.short.rescan");
        KEY_LABELS.put(FORCE_KEY_NAME, "key.short.force");
        KEY_LABELS.put(ITEM_QA_KEY_NAME, "key.short.item_qa");
        KEY_LABELS.put(COPY_TOOLTIP_KEY_NAME, "key.short.copy_tooltip");
        KEY_TIPS.put(TOGGLE_KEY_NAME, "field.toggle_key");
        KEY_TIPS.put(RESCAN_KEY_NAME, "field.rescan_key");
        KEY_TIPS.put(FORCE_KEY_NAME, "field.force_key");
        KEY_TIPS.put(ITEM_QA_KEY_NAME, "field.item_qa_key");
        KEY_TIPS.put(COPY_TOOLTIP_KEY_NAME, "field.copy_tooltip_key");
    }

    private static final class KeyDraft {
        InputConstants.Key pending;
        boolean capturing;
        Button button;
    }

    private final ModConfig config;
    private final ConfigManager configManager;
    private final com.tongyongfanyi.translate.TranslationManager translationManager;
    private final Map<String, KeyDraft> keyDrafts = new LinkedHashMap<>();
    private Button showOriginalButton;
    private Boolean pendingShowOriginal;

    public HotkeysScreen(ModConfig config, ConfigManager configManager,
                         com.tongyongfanyi.translate.TranslationManager translationManager, Screen back) {
        super(I18n.c("title.hotkeys"), back);
        this.config = config;
        this.configManager = configManager;
        this.translationManager = translationManager;
        for (String name : KEY_LABELS.keySet()) {
            keyDrafts.put(name, new KeyDraft());
        }
    }

    @Override
    protected void rebuild() {
        header(I18n.t("section.display"));
        showOriginalButton = FyButton.builder(
                        stateText(showOriginalLabel(), wantedShowOriginal()), btn -> {
                            if (translationManager != null) {
                                boolean next = !wantedShowOriginal();
                                pendingShowOriginal = next;
                                btn.setMessage(stateText(showOriginalLabel(), next));
                            }
                        })
                .bounds(contentX(), baseY, W, H).build();
        addRenderableWidget(showOriginalButton);
        baseY += ROW_GAP;

        put(toggle(I18n.t("toggle.hud"), config.showHudStatus, on -> {
            config.showHudStatus = on;
            dirtyConfig();
        }));

        header(I18n.t("section.hotkeys"));
        for (Map.Entry<String, String> spec : KEY_LABELS.entrySet()) {
            final String name = spec.getKey();
            final KeyDraft d = keyDrafts.get(name);
            d.button = FyButton.builder(keyButtonText(name, d), btn -> {
                        clearCapturing();
                        d.capturing = true;
                        btn.setMessage(keyButtonText(name, d));
                    })
                    .tooltip(com.tongyongfanyi.compat.Tooltip.create(
                            I18n.c(KEY_TIPS.getOrDefault(name, spec.getValue()))))
                    .bounds(contentX(), baseY, W, H).build();
            addRenderableWidget(d.button);
            baseY += ROW_GAP;
            put(FyButton.builder(I18n.c("button.key_reset", I18n.t(KEY_LABELS.get(name))), btn -> {
                        KeyMapping mapping = Keys.get(name);
                        if (mapping != null) {
                            d.capturing = false;
                            applyKeyBinding(name, mapping.getDefaultKey());
                            refreshKeyWidgets();
                        }
                    }).bounds(0, 0, W, H).build());
        }
    }

    /** HUD 开关：本页直接改 config 并写盘（它不涉及重启/重建，即时生效安全） */
    private void dirtyConfig() {
        if (configManager != null && config != null) {
            configManager.save(config);
        }
    }

    private <T extends AbstractWidget> void put(T w) {
        w.x = contentX();
        w.y = baseY;
        addRenderableWidget(w);
        baseY += ROW_GAP;
    }

    // ---- 快捷键联动（实现 HotkeyAwareScreen）----

    @Override
    public boolean isCapturingKey() {
        return capturingName() != null;
    }

    private String capturingName() {
        for (Map.Entry<String, KeyDraft> e : keyDrafts.entrySet()) {
            if (e.getValue().capturing) {
                return e.getKey();
            }
        }
        return null;
    }

    private void clearCapturing() {
        for (KeyDraft d : keyDrafts.values()) {
            d.capturing = false;
        }
    }

    private InputConstants.Key wantedKey(String name) {
        KeyDraft d = keyDrafts.get(name);
        if (d != null && d.pending != null) {
            return d.pending;
        }
        KeyMapping mapping = Keys.get(name);
        if (mapping == null) {
            return null;
        }
        try {
            return InputConstants.getKey(mapping.saveString());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private String boundKeyName(String name) {
        InputConstants.Key key = wantedKey(name);
        return key == null || key.equals(InputConstants.UNKNOWN)
                ? I18n.t("key.unbound") : key.getDisplayName().getString();
    }

    private String showOriginalLabel() {
        return I18n.t("toggle.showoriginal", boundKeyName(TOGGLE_KEY_NAME));
    }

    private boolean wantedShowOriginal() {
        return pendingShowOriginal != null
                ? pendingShowOriginal
                : (translationManager != null && translationManager.isShowingOriginal());
    }

    private Component keyButtonText(String name, KeyDraft d) {
        if (d.capturing) {
            return Component.literal(I18n.t("key.capture"));
        }
        String label = boundKeyName(name);
        String conflict = conflictName(name, wantedKey(name));
        if (conflict != null) {
            label = I18n.t("key.conflict", label, conflict);
        }
        return Component.literal(I18n.t("state.row", I18n.t(KEY_LABELS.get(name)), label));
    }

    private String conflictName(String name, InputConstants.Key key) {
        if (minecraft == null || key == null || key.equals(InputConstants.UNKNOWN)) {
            return null;
        }
        KeyMapping self = Keys.get(name);
        for (KeyMapping mapping : minecraft.options.keyMappings) {
            if (mapping != self && Keys.matches(mapping, key)) {
                return Component.translatable(mapping.getName()).getString();
            }
        }
        return null;
    }

    private void refreshKeyWidgets() {
        for (Map.Entry<String, String> spec : KEY_LABELS.entrySet()) {
            KeyDraft d = keyDrafts.get(spec.getKey());
            if (d != null && d.button != null) {
                d.button.setMessage(keyButtonText(spec.getKey(), d));
            }
        }
        if (showOriginalButton != null) {
            showOriginalButton.setMessage(stateText(showOriginalLabel(), wantedShowOriginal()));
        }
    }

    private void applyKeyBinding(String name, InputConstants.Key pending) {
        KeyMapping mapping = Keys.get(name);
        if (mapping == null) {
            return;
        }
        mapping.setKey(pending);
        KeyMapping.resetMapping();
        if (minecraft != null) {
            minecraft.options.save();
        }
        KeyDraft d = keyDrafts.get(name);
        if (d != null) {
            d.pending = null;
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        KeyEvent event = new KeyEvent(keyCode, scanCode, modifiers);
        String name = capturingName();
        if (name != null) {
            KeyDraft d = keyDrafts.get(name);
            d.capturing = false;
            applyKeyBinding(name,
                    event.isEscape() ? InputConstants.UNKNOWN : event.asInputKey());
            refreshKeyWidgets();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        MouseButtonEvent event = new MouseButtonEvent(mouseX, mouseY, button);
        String name = capturingName();
        if (name != null) {
            if (getChildAt(event.x(), event.y()).isPresent()) {
                clearCapturing();
                refreshKeyWidgets();
                return super.mouseClicked(mouseX, mouseY, button);
            }
            KeyDraft d = keyDrafts.get(name);
            d.capturing = false;
            applyKeyBinding(name, InputConstants.Type.MOUSE.getOrCreate(event.button()));
            refreshKeyWidgets();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void tick() {
        super.tick();
        if (showOriginalButton != null && translationManager != null && pendingShowOriginal == null) {
            Component want = stateText(showOriginalLabel(),
                    translationManager.isShowingOriginal());
            if (!want.getString().equals(showOriginalButton.getMessage().getString())) {
                showOriginalButton.setMessage(want);
            }
        }
    }

    /** 显示原文开关：本页即时生效 */
    @Override
    protected void onDone() {
        if (pendingShowOriginal != null && translationManager != null) {
            translationManager.setShowOriginal(pendingShowOriginal);
            TongyongfanyiClient.refreshChatLayout();
        }
        super.onDone();
    }

    @Override
    public void syncShowOriginalFromHotkey(boolean showingOriginal) {
        pendingShowOriginal = null;
        if (showOriginalButton != null) {
            showOriginalButton.setMessage(stateText(showOriginalLabel(), showingOriginal));
        }
    }

    @Override
    protected void extractFooter(Gfx graphics, int x) {
        super.extractFooter(graphics, x);
        graphics.text(font, I18n.t("tip.hotkeys_direct"), x, height - 58, 0xFF808080);
    }
}
