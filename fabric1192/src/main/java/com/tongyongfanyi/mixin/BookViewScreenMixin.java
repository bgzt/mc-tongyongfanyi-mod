package com.tongyongfanyi.mixin;

import com.tongyongfanyi.translate.TranslationHelper;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * 成书阅读界面（{@code BookViewScreen}）整页文字翻译（1.19.2 版）。
 *
 * <p>1.19.2 没有独立的 {@code visitText} 方法，页面折行是 {@code render} 里
 * 「页号变了才重算」的缓存逻辑。这里在 {@code render} 开头自己判重：
 * 原文没变就直接返回，只有原文变了或上一轮还没译文（每 10 帧复查）才重新翻译并折行。
 */
@Mixin(BookViewScreen.class)
public abstract class BookViewScreenMixin {

    /** 原版 TEXT_WIDTH */
    @Unique
    private static final int TYFY_TEXT_WIDTH = 114;

    @Unique
    private static final Style TYFY_PAGE_STYLE = Style.EMPTY.withColor(-16777216);

    @Shadow
    private int cachedPage;

    @Shadow
    private int currentPage;

    @Shadow
    private List<FormattedCharSequence> cachedPageComponents;

    @Shadow
    private BookViewScreen.BookAccess bookAccess;

    @Shadow
    private Component pageMsg;

    @Unique
    private String tyfy$srcKey;

    @Unique
    private String tyfy$shownKey;

    @Unique
    private boolean tyfy$pending;

    @Unique
    private int tyfy$tick;

    @Unique
    private int tyfy$retries;

    @Inject(method = "render", at = @At("HEAD"))
    private void tyfy$translatePage(PoseStack poseStack, int mouseX, int mouseY, float partialTick,
                                    CallbackInfo ci) {
        try {
            if (bookAccess == null) {
                return;
            }
            FormattedText raw = bookAccess.getPage(currentPage);
            if (raw == null) {
                return;
            }
            Component page = raw instanceof Component c ? c : Component.literal(raw.getString());
            // 我们的 HEAD 会把 cachedPage 对齐导致原版跳过页面指示器初始化，这里补上
            pageMsg = Component.translatable("book.pageIndicator", currentPage + 1,
                    Math.max(bookAccess.getPageCount(), 1));
            String srcKey = currentPage + "\u0000"
                    + (TranslationHelper.showingOriginal() ? "O" : "T") + "\u0000"
                    + page.getString();

            boolean check;
            if (!srcKey.equals(tyfy$srcKey)) {
                check = true;
                tyfy$retries = 0;
            } else if (tyfy$pending && (++tyfy$tick % 10) == 0 && tyfy$retries < 200) {
                check = true;
            } else {
                check = false;
            }
            if (!check) {
                return;
            }

            Component shown = TranslationHelper.translateBookPage(page);
            tyfy$pending = shown == page;
            if (tyfy$pending) {
                tyfy$retries++;
            }
            String shownKey = currentPage + "\u0000" + shown.getString();
            if (!srcKey.equals(tyfy$srcKey)) {
                tyfy$srcKey = srcKey;
            }
            if (shownKey.equals(tyfy$shownKey)) {
                // 显示内容没变：保留现有折行，只把缓存页号对齐，防止原版用英文重算覆盖
                cachedPage = currentPage;
                return;
            }
            tyfy$shownKey = shownKey;

            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.font == null) {
                return;
            }
            cachedPageComponents = mc.font.split(
                    ComponentUtils.mergeStyles(shown.copy(), TYFY_PAGE_STYLE), TYFY_TEXT_WIDTH);
            // 让原版「页号变了才重算」的逻辑跳过，避免它拿英文覆盖刚翻好的行
            cachedPage = currentPage;
        } catch (Throwable t) {
            tyfy$srcKey = null;
            tyfy$shownKey = null;
            tyfy$pending = false;
        }
    }
}
