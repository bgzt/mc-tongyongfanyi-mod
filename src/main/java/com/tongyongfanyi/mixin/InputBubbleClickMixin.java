package com.tongyongfanyi.mixin;

import com.tongyongfanyi.translate.InputTranslate;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 点击译文气泡：把输入框内容替换成气泡里的译文。
 *
 * <p>26.2 里 Screen 的鼠标点击走 {@link ContainerEventHandler} 的默认方法，
 * 所以在这里拦。只处理 {@link Screen} 本身（不是 EditBox 等子控件），
 * 且只有命中气泡矩形时才吞掉点击；其余一律交给原版。
 */
@Mixin(ContainerEventHandler.class)
public interface InputBubbleClickMixin {
    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    default void tyfy$clickBubble(MouseButtonEvent event, boolean doubled,
                                  CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (event.button() != 0) {
            return;   // 只处理左键
        }
        if (InputTranslate.get().onClick(event.x(), event.y())) {
            cir.setReturnValue(true);
        }
    }
}
