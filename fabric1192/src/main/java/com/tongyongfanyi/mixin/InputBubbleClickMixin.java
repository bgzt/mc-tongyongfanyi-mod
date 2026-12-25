package com.tongyongfanyi.mixin;

import com.tongyongfanyi.translate.InputTranslate;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 点击译文气泡：把输入框内容替换成气泡里的译文（1.19.2 签名版）。
 */
@Mixin(ContainerEventHandler.class)
public interface InputBubbleClickMixin {
    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    default void tyfy$clickBubble(double mouseX, double mouseY, int button,
                                  CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (button != 0) {
            return;   // 只处理左键
        }
        if (InputTranslate.get().onClick(mouseX, mouseY)) {
            cir.setReturnValue(true);
        }
    }
}
