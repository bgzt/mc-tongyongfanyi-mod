package com.tongyongfanyi.mixin;

import com.tongyongfanyi.config.WikiQaScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 把 Wiki 问答浮层画在「其它 Screen（物品栏、箱子、JEI 等）」之上。
 *
 * <p>渲染顺序在原版是 HUD → Overlay → Screen。HudMixin 只能画在 Screen 之前，会被
 * 物品栏背景盖住；所以有 Screen 时改在这里——每个 Screen 绘制收尾时把浮层补到最上层，
 * 效果等同 JEI 寄生在容器界面上。
 *
 * <p>守卫 {@code isFloating()}：面板自己作为 Screen（交互态）时跳过，避免重复绘制。
 */
@Mixin(Screen.class)
public abstract class WikiOverlayDrawMixin {
    @Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("TAIL"))
    private void tyfy$drawWikiOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                      float delta, CallbackInfo ci) {
        if (!WikiQaScreen.isFloating()) {
            return;
        }
        // 当前实例就是面板本身（交互态）时 isFloating 为 false，已排除
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        graphics.nextStratum();
        WikiQaScreen.drawFloating(graphics, mc.getWindow().getGuiScaledWidth(),
                mc.getWindow().getGuiScaledHeight(), mouseX, mouseY, delta, true);
    }
}
