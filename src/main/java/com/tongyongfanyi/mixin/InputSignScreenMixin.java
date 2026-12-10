package com.tongyongfanyi.mixin;

import com.tongyongfanyi.translate.InputTranslate;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 输入翻译：告示牌当前行的中文在保存时换成译文 */
@Mixin(AbstractSignEditScreen.class)
public abstract class InputSignScreenMixin {
    @Unique
    private boolean tyfySending;

    @Inject(method = "onDone", at = @At("HEAD"), cancellable = true)
    private void tyfy$translateSign(CallbackInfo ci) {
        if (tyfySending) {
            return;
        }
        EditBox focused = null;
        if ((Object) this instanceof Screen screen && screen instanceof ContainerEventHandler handler
                && handler.getFocused() instanceof EditBox edit) {
            focused = edit;
        }
        if (focused == null) {
            return;
        }
        ci.cancel();
        EditBox box = focused;
        InputTranslate.get().intercept(box.getValue(), translated -> {
            box.setValue(translated);
            tyfySending = true;
            try {
                // onDone 是父类里的私有方法，反射调一次；tyfySending 防止再次被拦
                var m = AbstractSignEditScreen.class.getDeclaredMethod("onDone");
                m.setAccessible(true);
                m.invoke(this);
            } catch (Exception ignored) {
            } finally {
                tyfySending = false;
            }
        });
    }
}
