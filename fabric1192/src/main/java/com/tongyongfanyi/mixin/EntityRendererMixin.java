package com.tongyongfanyi.mixin;

import com.tongyongfanyi.translate.TranslationHelper;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** 实体/玩家头顶名牌翻译（生物名字、玩家名字）。1.19.2 没有 getNameTag，直接改 renderNameTag 的组件入参 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin {
    @ModifyVariable(method = "renderNameTag", at = @At("HEAD"), argsOnly = true)
    private Component tyfy$translateNameTag(Component component) {
        return TranslationHelper.translateHud(component);
    }
}
