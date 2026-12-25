package com.tongyongfanyi.mixin;

import com.tongyongfanyi.compat.CharacterEvent;
import com.tongyongfanyi.compat.MouseButtonEvent;
import com.tongyongfanyi.config.WikiQaScreen;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Wiki 问答「可交互浮层」事件分流（1.19.2 签名版）。
 * 浮层态把落在面板内的鼠标/键盘事件转给面板并吞掉，面板外的放行给底层界面。
 */
@Mixin(ContainerEventHandler.class)
public interface WikiOverlayMixin {
    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    default void tyfy$wikiOverlayClick(double mouseX, double mouseY, int button,
                                       CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (WikiQaScreen.floatingMouseClick(new MouseButtonEvent(mouseX, mouseY, button), false)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true)
    default void tyfy$wikiOverlayRelease(double mouseX, double mouseY, int button,
                                         CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (WikiQaScreen.floatingMouseRelease(new MouseButtonEvent(mouseX, mouseY, button))) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    default void tyfy$wikiOverlayDrag(double mouseX, double mouseY, int button,
                                      double dragX, double dragY,
                                      CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (WikiQaScreen.floatingMouseDrag(new MouseButtonEvent(mouseX, mouseY, button), dragX, dragY)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    default void tyfy$wikiOverlayScroll(double mouseX, double mouseY, double vert,
                                        CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (WikiQaScreen.floatingMouseScroll(mouseX, mouseY, 0.0, vert)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "charTyped", at = @At("HEAD"), cancellable = true)
    default void tyfy$wikiOverlayChar(char codePoint, int modifiers,
                                      CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (WikiQaScreen.floatingCharTyped(new CharacterEvent(codePoint))) {
            cir.setReturnValue(true);
        }
    }
}
