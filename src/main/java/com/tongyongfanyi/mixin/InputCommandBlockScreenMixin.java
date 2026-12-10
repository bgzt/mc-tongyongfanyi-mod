package com.tongyongfanyi.mixin;

import com.tongyongfanyi.translate.InputTranslate;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.inventory.AbstractCommandBlockEditScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 输入翻译：命令方块里的中文命令文本在保存时换成译文 */
@Mixin(AbstractCommandBlockEditScreen.class)
public abstract class InputCommandBlockScreenMixin {
    @Unique
    private boolean tyfySending;

    @Inject(method = "onDone", at = @At("HEAD"), cancellable = true)
    private void tyfy$translateCommand(CallbackInfo ci) {
        if (tyfySending) {
            return;
        }
        EditBox focused = null;
        if ((Object) this instanceof ContainerEventHandler handler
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
                var m = AbstractCommandBlockEditScreen.class.getDeclaredMethod("onDone");
                m.setAccessible(true);
                m.invoke(this);
            } catch (Exception ignored) {
            } finally {
                tyfySending = false;
            }
        });
    }
}
