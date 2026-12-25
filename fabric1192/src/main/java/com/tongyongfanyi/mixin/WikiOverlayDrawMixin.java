package com.tongyongfanyi.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.tongyongfanyi.compat.Gfx;
import com.tongyongfanyi.config.WikiQaScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 把 Wiki 问答浮层画在「其它 Screen（物品栏、箱子、JEI 等）」之上（1.19.2 版）。
 *
 * <p>1.19.2 的 Screen 没有 26.x 的 extractRenderState 分层，直接在 {@code Screen.render}
 * 尾部补画浮层即可，效果等同 JEI 寄生在容器界面上。
 */
@Mixin(Screen.class)
public abstract class WikiOverlayDrawMixin {
    @Inject(method = "render", at = @At("TAIL"))
    private void tyfy$drawWikiOverlay(PoseStack poseStack, int mouseX, int mouseY,
                                      float delta, CallbackInfo ci) {
        if (!WikiQaScreen.isFloating()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        Gfx graphics = new Gfx(poseStack, (Screen) (Object) this);
        WikiQaScreen.drawFloating(graphics, mc.getWindow().getGuiScaledWidth(),
                mc.getWindow().getGuiScaledHeight(), mouseX, mouseY, delta, true);
    }
}
