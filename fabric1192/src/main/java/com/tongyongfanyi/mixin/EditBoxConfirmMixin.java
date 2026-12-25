package com.tongyongfanyi.mixin;

import com.tongyongfanyi.translate.InputTranslate;
import net.minecraft.client.gui.components.EditBox;
import com.tongyongfanyi.compat.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Locale;

/**
 * 输入翻译通用保底：所有 EditBox 按回车确认时，先把内容换成译文，再走原版流程。
 *
 * <p>之前只覆盖了聊天/告示牌/书/铁砧/命令方块五类，Hypixel 拍卖行、集市等自定义
 * 搜索框漏掉了。这里在 EditBox 层统一拦，能覆盖任何用 EditBox 的输入界面。
 *
 * <p>以 {@code /} 开头的普通命令仍然跳过，避免改坏命令名/玩家名；只对常见的搜索
 * 命令翻译其参数部分（如 {@code /bz search 鸡肉} → {@code /bz search chicken}）。
 */
@Mixin(EditBox.class)
public abstract class EditBoxConfirmMixin {
    private static final String[] SEARCH_PREFIXES = {
            "/bz search ", "/ah search ", "/auction search ", "/search "
    };

    @Unique
    private boolean tyfyInConfirm;

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void tyfy$translateOnConfirm(int keyCode, int scanCode, int modifiers,
                                         CallbackInfoReturnable<Boolean> cir) {
        KeyEvent event = new KeyEvent(keyCode, scanCode, modifiers);
        if (tyfyInConfirm || !event.isConfirmation() || !InputTranslate.get().enabled()) {
            return;
        }
        EditBox self = (EditBox) (Object) this;
        if (!self.isFocused()) {
            return;
        }
        String value = self.getValue();
        if (value == null || value.isEmpty()) {
            return;
        }
        if (event.isEscape()) {
            InputTranslate.get().cancelSends();
            return;
        }
        // 玩家点了气泡、输入框已被换成译文：这就是最终要发的内容，直接走原版，不再翻译
        if (InputTranslate.get().isApplied(value)) {
            return;
        }

        String prefix = "";
        String rest = value;
        if (value.startsWith("/")) {
            String lower = value.toLowerCase(Locale.ROOT);
            for (String candidate : SEARCH_PREFIXES) {
                if (lower.startsWith(candidate)) {
                    prefix = value.substring(0, candidate.length());
                    rest = value.substring(candidate.length());
                    break;
                }
            }
            if (prefix.isEmpty()) {
                return;   // 普通命令不动，防止改坏
            }
        }
        if (rest.isEmpty()) {
            return;
        }

        final String cmdPrefix = prefix;
        cir.setReturnValue(true);
        tyfyInConfirm = true;
        InputTranslate.get().intercept(rest, translated -> {
            try {
                self.setValue(cmdPrefix + translated);
                tyfyInConfirm = true;
                self.keyPressed(keyCode, scanCode, modifiers);   // 走回原版：搜索框/告示牌/聊天据此发包
            } finally {
                tyfyInConfirm = false;
            }
        });
    }
}
