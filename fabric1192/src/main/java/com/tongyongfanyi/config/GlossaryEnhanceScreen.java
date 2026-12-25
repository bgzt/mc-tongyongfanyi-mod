package com.tongyongfanyi.config;


import com.tongyongfanyi.compat.FyButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 「词表与增强」聚合页：把三个相关子页收在一个入口下。
 *
 * <ul>
 *   <li>游戏词表（SkyBlock 术语 / 物品名 / 检查更新）</li>
 *   <li>翻译优先级（各类文字的翻译先后与限速）</li>
 *   <li>自定义翻译（玩家自己指定的译名）</li>
 * </ul>
 * 这些页面内容各自独立，合并菜单入口即可，不需要改动它们的实现。
 */
public class GlossaryEnhanceScreen extends BaseSettingsScreen {
    private static final int W = 180;
    private static final int H = 20;
    private static final int ROW_GAP = 26;

    private final ModConfig config;
    private final ConfigManager configManager;
    private final com.tongyongfanyi.translate.TranslationManager translationManager;

    public GlossaryEnhanceScreen(ModConfig config, ConfigManager configManager,
                                 com.tongyongfanyi.translate.TranslationManager translationManager,
                                 Screen back) {
        super(I18n.c("title.glossary"), back);
        this.config = config;
        this.configManager = configManager;
        this.translationManager = translationManager;
    }

    @Override
    protected void rebuild() {
        header(I18n.t("section.glossary"));
        entry("button.skyblock", () -> new SkyblockScreen(config, configManager, translationManager, this));
        entry("button.priority", () -> new PriorityScreen(config, configManager, this));
        entry("button.custom", () -> new CustomTranslateScreen(translationManager, this));
    }

    private void entry(String labelKey, java.util.function.Supplier<Screen> target) {
        Button b = FyButton.builder(I18n.c(labelKey), btn -> {
            if (minecraft != null) {
                minecraft.setScreen(target.get());
            }
        }).bounds(contentX(), baseY, W, H).build();
        addRenderableWidget(b);
        baseY += ROW_GAP;
    }
}
