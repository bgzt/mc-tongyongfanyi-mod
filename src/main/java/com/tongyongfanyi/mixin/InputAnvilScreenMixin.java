package com.tongyongfanyi.mixin;

import com.tongyongfanyi.translate.InputTranslate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.protocol.game.ServerboundRenameItemPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 输入翻译：铁砧改名是边打字边发包的，原版在回车时再补一次最终名字。
 * 这里把那次最终名字换成译文后发包；功能关闭时完全不插手。
 */
@Mixin(AnvilScreen.class)
public abstract class InputAnvilScreenMixin {
    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void tyfy$translateRename(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (!event.isConfirmation() || !InputTranslate.get().enabled()) {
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
        cir.setReturnValue(true);
        cir.cancel();
        InputTranslate.get().intercept(focused.getValue(), translated -> {
            Minecraft client = Minecraft.getInstance();
            if (client.getConnection() != null) {
                client.getConnection().send(new ServerboundRenameItemPacket(translated));
            }
        });
    }
}
