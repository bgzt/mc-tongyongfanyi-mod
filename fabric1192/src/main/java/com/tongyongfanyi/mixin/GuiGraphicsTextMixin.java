package com.tongyongfanyi.mixin;

import com.tongyongfanyi.compat.Gfx;
import com.tongyongfanyi.translate.HoverTextTracker;
import com.tongyongfanyi.translate.TranslationHelper;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 1.19.2 文字绘制翻译钩子（类名沿用 26.x 的 GuiGraphicsTextMixin）。
 *
 * <p>1.19.2 没有 GuiGraphics 这个统一绘制类：大多数界面最终都会走
 * {@code Font.draw/drawShadow}（GuiComponent.drawString 也只是转调这里），
 * 所以挂在 Font 上即可覆盖原版与模组的各种文字绘制。
 * 同时把画过的文字记进 {@link HoverTextTracker}，鼠标指向重译才能命中。
 */
@Mixin(Font.class)
public abstract class GuiGraphicsTextMixin {

    @ModifyVariable(method = "drawShadow(Lcom/mojang/blaze3d/vertex/PoseStack;Ljava/lang/String;FFI)I",
            at = @At("HEAD"), argsOnly = true)
    private String tyfy$t1(String s) {
        return TranslationHelper.translateRenderString(s);
    }

    @ModifyVariable(method = "drawShadow(Lcom/mojang/blaze3d/vertex/PoseStack;Ljava/lang/String;FFIZ)I",
            at = @At("HEAD"), argsOnly = true)
    private String tyfy$t2(String s) {
        return TranslationHelper.translateRenderString(s);
    }

    @ModifyVariable(method = "draw(Lcom/mojang/blaze3d/vertex/PoseStack;Ljava/lang/String;FFI)I",
            at = @At("HEAD"), argsOnly = true)
    private String tyfy$t3(String s) {
        return TranslationHelper.translateRenderString(s);
    }

    @ModifyVariable(method = "drawShadow(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/network/chat/Component;FFI)I",
            at = @At("HEAD"), argsOnly = true)
    private Component tyfy$t4(Component c) {
        return TranslationHelper.translateRender(c);
    }

    @ModifyVariable(method = "draw(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/network/chat/Component;FFI)I",
            at = @At("HEAD"), argsOnly = true)
    private Component tyfy$t5(Component c) {
        return TranslationHelper.translateRender(c);
    }

    @ModifyVariable(method = "drawShadow(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/util/FormattedCharSequence;FFI)I",
            at = @At("HEAD"), argsOnly = true)
    private FormattedCharSequence tyfy$t6(FormattedCharSequence seq) {
        return TranslationHelper.translateRenderSequence(seq);
    }

    @ModifyVariable(method = "draw(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/util/FormattedCharSequence;FFI)I",
            at = @At("HEAD"), argsOnly = true)
    private FormattedCharSequence tyfy$t7(FormattedCharSequence seq) {
        return TranslationHelper.translateRenderSequence(seq);
    }

    @ModifyVariable(method = "drawWordWrap(Lnet/minecraft/network/chat/FormattedText;IIII)V",
            at = @At("HEAD"), argsOnly = true)
    private FormattedText tyfy$t8(FormattedText text) {
        return TranslationHelper.translateRenderFormattedText(text);
    }

    // ------------------------------------------------------------------
    // 记录画过的文字，供「鼠标指向重译」命中测试使用
    // ------------------------------------------------------------------

    @Inject(method = "drawShadow(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/network/chat/Component;FFI)I",
            at = @At("HEAD"))
    private void tyfy$recordComponent(PoseStack poseStack, Component component, float x, float y, int color,
                                      CallbackInfoReturnable<Integer> cir) {
        try {
            Gfx gfx = tyfy$gfx(poseStack);
            if (gfx != null && component != null) {
                HoverTextTracker.recordSequence(gfx, (Font) (Object) this,
                        component.getVisualOrderText(), (int) x, (int) y);
            }
        } catch (Throwable ignored) {
        }
    }

    @Inject(method = "drawShadow(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/util/FormattedCharSequence;FFI)I",
            at = @At("HEAD"))
    private void tyfy$recordSequence(PoseStack poseStack, FormattedCharSequence seq, float x, float y, int color,
                                     CallbackInfoReturnable<Integer> cir) {
        try {
            Gfx gfx = tyfy$gfx(poseStack);
            if (gfx != null) {
                HoverTextTracker.recordSequence(gfx, (Font) (Object) this, seq, (int) x, (int) y);
            }
        } catch (Throwable ignored) {
        }
    }

    @Inject(method = "drawShadow(Lcom/mojang/blaze3d/vertex/PoseStack;Ljava/lang/String;FFI)I",
            at = @At("HEAD"))
    private void tyfy$recordString(PoseStack poseStack, String text, float x, float y, int color,
                                   CallbackInfoReturnable<Integer> cir) {
        try {
            Gfx gfx = tyfy$gfx(poseStack);
            if (gfx != null) {
                HoverTextTracker.record(gfx, (Font) (Object) this, text, (int) x, (int) y, false);
            }
        } catch (Throwable ignored) {
        }
    }

    private static Gfx tyfy$gfx(PoseStack poseStack) {
        Minecraft mc = Minecraft.getInstance();
        return mc == null ? null : new Gfx(poseStack, mc.screen);
    }
}
