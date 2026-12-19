package com.tongyongfanyi.mixin;

import com.tongyongfanyi.config.WikiQaScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Wiki 浮层的键盘兜底：{@code Screen.keyPressed} 覆写了 {@code ContainerEventHandler}
 * 的默认实现，接口层注入拦不到，所以直接在 Screen 层补一刀。
 *
 * <p>只在浮层态生效：输入框聚焦时把按键转给面板（回车提交/Esc 释放焦点）；
 * 输入框未聚焦时按 Esc 不再关闭 Wiki 面板——面板只会由右上角 × 按钮关闭，
 * Esc 交回底层界面按原版处理（例如关掉物品栏），Wiki 浮层继续显示。
 */
@Mixin(Screen.class)
public abstract class WikiOverlayScreenKeyMixin {
    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void tyfy$wikiOverlayScreenKey(KeyEvent event,
                                           CallbackInfoReturnable<Boolean> cir) {
        if (!WikiQaScreen.isFloating()) {
            return;
        }
        // 面板自己就是当前 Screen（交互态）不走浮层，isFloating 已排除
        // 截图预览态：输入框没聚焦时也要能用 Delete 删图
        if (WikiQaScreen.floatingDeleteCapture(event)) {
            cir.setReturnValue(true);
            return;
        }
        if (WikiQaScreen.hasFloatingFocus()) {
            if (WikiQaScreen.floatingKeyPressed(event)) {
                cir.setReturnValue(true);
            }
            return;
        }
        // 输入框没聚焦：Esc 不再关闭 Wiki 面板（唯一关闭入口是右上角 ×）。
        // 不消费事件，让 Esc 交给底层界面按原版处理（关物品栏/回游戏），Wiki 浮层继续显示。
        // 注意：这里刻意不调用 cir.setReturnValue，也不 setActive(null)。
    }
}
