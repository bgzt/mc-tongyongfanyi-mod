package com.tongyongfanyi.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.tongyongfanyi.translate.TranslationHelper;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** 居中文字在入口先翻译：x 坐标按译文宽度计算，否则中文会偏左 */
@Mixin(GuiComponent.class)
public abstract class GuiComponentTextMixin {
    @ModifyVariable(method = "drawCenteredString(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V",
            at = @At("HEAD"), argsOnly = true)
    private static String tyfy$centeredString(String s) {
        return TranslationHelper.translateRenderString(s);
    }

    @ModifyVariable(method = "drawCenteredString(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V",
            at = @At("HEAD"), argsOnly = true)
    private static Component tyfy$centeredComponent(Component c) {
        return TranslationHelper.translateRender(c);
    }

    @ModifyVariable(method = "drawCenteredString(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)V",
            at = @At("HEAD"), argsOnly = true)
    private static FormattedCharSequence tyfy$centeredSequence(FormattedCharSequence s) {
        return TranslationHelper.translateRenderSequence(s);
    }
}
