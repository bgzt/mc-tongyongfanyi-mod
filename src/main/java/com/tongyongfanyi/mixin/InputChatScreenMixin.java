package com.tongyongfanyi.mixin;

import com.tongyongfanyi.translate.InputTranslate;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 输入翻译：聊天发送时把中文换成译文再交给原版发送 */
@Mixin(ChatScreen.class)
public abstract class InputChatScreenMixin {
    @Unique
    private boolean tyfySending;
    @Unique
    private boolean tyfyWaiting;

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void tyfy$cancelWait(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (tyfyWaiting && event.isEscape()) {
            tyfyWaiting = false;
            InputTranslate.get().cancelSends();
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "handleChatInput", at = @At("HEAD"), cancellable = true)
    private void tyfy$translateChat(String message, boolean addToHistory, CallbackInfo ci) {
        if (tyfySending) {
            return;
        }
        ci.cancel();
        if (tyfyWaiting) {
            return;   // 已在等译文，重复回车不再排队
        }
        tyfyWaiting = true;
        InputTranslate.get().intercept(message, translated -> {
            tyfyWaiting = false;
            tyfySending = true;
            try {
                ((ChatScreen) (Object) this).handleChatInput(translated, addToHistory);
            } finally {
                tyfySending = false;
            }
        });
    }
}
