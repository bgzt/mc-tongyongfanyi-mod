package com.tongyongfanyi.mixin;

import com.tongyongfanyi.translate.TranslationHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Function;

/**
 * 告示牌文字翻译（1.19.2 版）。
 *
 * <p>1.19.2 没有独立的 {@code SignText} 类，四行文字直接存在 {@link SignBlockEntity} 上，
 * 渲染时由 {@code SignRenderer} 调用 {@code getRenderMessages(filtered, converter)} 拿到
 * 4 行 {@link FormattedCharSequence}。这里拦同一个入口，在「组件 → 字形序列」之前把每行换成译文，
 * 颜色、发光、点击事件仍由原版 converter 生成。
 *
 * <p>原版方法会把结果缓存进 {@code renderMessages}，第一帧拿到的英文会被永久缓存；
 * 所以这里维护自己的缓存：原文没变直接返回上次结果，仍有英文残留时每 10 帧复查一次。
 */
@Mixin(SignBlockEntity.class)
public abstract class SignTextMixin {

    @Shadow
    public abstract Component getMessage(int index, boolean filtered);

    @Unique
    private FormattedCharSequence[] tyfy$lines;

    @Unique
    private String tyfy$sourceKey;

    @Unique
    private boolean tyfy$waiting;

    @Unique
    private int tyfy$tick;

    @Unique
    private int tyfy$retries;

    @Inject(method = "getRenderMessages", at = @At("HEAD"), cancellable = true)
    private void tyfy$translatedRenderMessages(boolean filtered,
                                               Function<Component, FormattedCharSequence> converter,
                                               CallbackInfoReturnable<FormattedCharSequence[]> cir) {
        try {
            boolean showingOriginal = TranslationHelper.showingOriginal();
            Component[] messages = new Component[4];
            StringBuilder keyBuilder = new StringBuilder();
            keyBuilder.append(showingOriginal ? "O" : "T");
            for (int i = 0; i < 4; i++) {
                messages[i] = getMessage(i, filtered);
                keyBuilder.append('\u0000').append(messages[i] == null ? "" : messages[i].getString());
            }
            String key = keyBuilder.toString();

            boolean recompute = tyfy$lines == null || !key.equals(tyfy$sourceKey);
            if (!recompute && tyfy$waiting) {
                recompute = (++tyfy$tick % 10) == 0 && tyfy$retries < 200;
            }
            if (!recompute) {
                cir.setReturnValue(tyfy$lines);
                return;
            }

            FormattedCharSequence[] lines = new FormattedCharSequence[4];
            boolean waiting = false;
            for (int i = 0; i < 4; i++) {
                Component translated = TranslationHelper.translateSign(
                        messages[i] == null ? Component.empty() : messages[i]);
                if (!showingOriginal && tyfy$hasLatin(translated.getString())) {
                    waiting = true;
                }
                lines[i] = converter.apply(translated);
            }

            if (!key.equals(tyfy$sourceKey)) {
                tyfy$retries = 0;
            } else {
                tyfy$retries++;
            }
            tyfy$lines = lines;
            tyfy$sourceKey = key;
            tyfy$waiting = waiting;
            cir.setReturnValue(lines);
        } catch (Throwable t) {
            // 任何意外都退回原版行为
            tyfy$lines = null;
            tyfy$sourceKey = null;
            tyfy$waiting = false;
        }
    }

    @Unique
    private static boolean tyfy$hasLatin(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                return true;
            }
        }
        return false;
    }
}
