package com.tongyongfanyi.mixin;

import com.tongyongfanyi.config.WikiQaScreen;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Wiki 问答的「可交互浮层」事件分流（JEI 式）。
 *
 * <p>浮层态（面板打开但当前是物品栏等别的 Screen）时，把落在问答面板内的鼠标/键盘事件
 * 转给面板处理并吞掉；面板外的事件一律放行给底层界面，因此物品栏照常点击操作。
 *
 * <p>26.2 里 Screen 的这些方法都走 {@link ContainerEventHandler} 的默认实现
 * （参见 InputBubbleClickMixin 的同款注入）。交互态（面板自己就是当前 Screen）由
 * {@link WikiQaScreen} 自身处理，这里用 isFloating() 守卫，不会重复。
 */
@Mixin(ContainerEventHandler.class)
public interface WikiOverlayMixin {
    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    default void tyfy$wikiOverlayClick(MouseButtonEvent event, boolean doubleClick,
                                       CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (WikiQaScreen.floatingMouseClick(event, doubleClick)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true)
    default void tyfy$wikiOverlayRelease(MouseButtonEvent event,
                                         CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (WikiQaScreen.floatingMouseRelease(event)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseDragged", at = @At("HEAD"), cancellable = true)
    default void tyfy$wikiOverlayDrag(MouseButtonEvent event, double dragX, double dragY,
                                      CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (WikiQaScreen.floatingMouseDrag(event, dragX, dragY)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    default void tyfy$wikiOverlayScroll(double mouseX, double mouseY, double horiz, double vert,
                                        CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (WikiQaScreen.floatingMouseScroll(mouseX, mouseY, horiz, vert)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "charTyped", at = @At("HEAD"), cancellable = true)
    default void tyfy$wikiOverlayChar(CharacterEvent event,
                                      CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof Screen)) {
            return;
        }
        if (WikiQaScreen.floatingCharTyped(event)) {
            cir.setReturnValue(true);
        }
    }

    // 键盘按下由 WikiOverlayScreenKeyMixin 在 Screen 层统一处理：Screen 覆写了 keyPressed，
    // 接口层注入不可靠且可能与 Screen 层重复触发（回车提交两次），故此处不再拦截。
}
