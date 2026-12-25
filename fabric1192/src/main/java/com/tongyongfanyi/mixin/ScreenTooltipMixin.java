package com.tongyongfanyi.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.tongyongfanyi.translate.TranslationHelper;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.List;

/** 1.19.2 tooltip 绘制入口翻译（物品提示、组件提示） */
@Mixin(Screen.class)
public abstract class ScreenTooltipMixin {
    @ModifyVariable(method = "renderTooltip(Lcom/mojang/blaze3d/vertex/PoseStack;Ljava/util/List;Ljava/util/Optional;II)V",
            at = @At("HEAD"), argsOnly = true)
    private List<Component> tyfy$translateTooltipList(List<Component> lines) {
        return TranslationHelper.translateTooltipLines(lines);
    }

    @ModifyVariable(method = "renderComponentTooltip(Lcom/mojang/blaze3d/vertex/PoseStack;Ljava/util/List;II)V",
            at = @At("HEAD"), argsOnly = true)
    private List<Component> tyfy$translateComponentTooltip(List<Component> lines) {
        return TranslationHelper.translateTooltipLines(lines);
    }
}
