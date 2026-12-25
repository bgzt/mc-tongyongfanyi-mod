package com.tongyongfanyi.mixin;

import com.tongyongfanyi.compat.KeyEvent;
import com.tongyongfanyi.config.WikiQaScreen;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Wiki 浮层的键盘兜底（1.19.2 签名版）：Screen.keyPressed 的接口层注入拦不到，直接在 Screen 层补 */
@Mixin(Screen.class)
public abstract class WikiOverlayScreenKeyMixin {
    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void tyfy$wikiOverlayScreenKey(int keyCode, int scanCode, int modifiers,
                                           CallbackInfoReturnable<Boolean> cir) {
        if (!WikiQaScreen.isFloating()) {
            return;
        }
        KeyEvent event = new KeyEvent(keyCode, scanCode, modifiers);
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
    }
}
