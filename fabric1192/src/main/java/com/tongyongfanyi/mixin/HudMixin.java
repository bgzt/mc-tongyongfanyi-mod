package com.tongyongfanyi.mixin;

import com.tongyongfanyi.TongyongfanyiClient;
import com.tongyongfanyi.compat.Gfx;
import com.tongyongfanyi.config.ModConfig;
import com.tongyongfanyi.local.BundledRuntime;
import com.tongyongfanyi.translate.TranslationHelper;
import com.tongyongfanyi.translate.TranslationManager;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 屏幕中央标题、副标题、动作栏文字翻译 + 左上角状态行（1.19.2 的 HUD 类叫 Gui） */
@Mixin(Gui.class)
public abstract class HudMixin {

    /** 屏幕中央大标题（title）翻译：只改客户端显示，不发包 */
    @ModifyVariable(method = "setTitle", at = @At("HEAD"), argsOnly = true)
    private Component tyfy$translateTitle(Component component) {
        return TranslationHelper.translateHud(component);
    }

    /** 屏幕中央副标题（subtitle）翻译 */
    @ModifyVariable(method = "setSubtitle", at = @At("HEAD"), argsOnly = true)
    private Component tyfy$translateSubtitle(Component component) {
        return TranslationHelper.translateHud(component);
    }

    /** 动作栏（overlay/物品栏上方居中文字）翻译 */
    @ModifyVariable(method = "setOverlayMessage", at = @At("HEAD"), argsOnly = true)
    private Component tyfy$translateOverlay(Component component) {
        return TranslationHelper.translateHud(component);
    }

    /** 状态行 + 世界内 Wiki 浮层：挂在 HUD 绘制尾部（1.19.2 的 Gui.render(PoseStack, float)） */
    @Inject(method = "render", at = @At("RETURN"))
    private void tyfy$drawStatusLine(PoseStack poseStack, float partialTick, CallbackInfo ci) {
        TongyongfanyiClient mod = TongyongfanyiClient.getInstance();
        if (mod == null) {
            return;
        }
        ModConfig config = mod.getConfig();
        if (config == null || !config.showHudStatus) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null) {
            return;
        }
        Gfx graphics = new Gfx(poseStack, mc.screen);
        Component line = statusLine(config, mod.getTranslationManager());
        TranslationHelper.beginSelfDraw();
        try {
            graphics.text(mc.font, line.getVisualOrderText(), 2, 2, 0xA8FFFFFF);
        } finally {
            TranslationHelper.endSelfDraw();
        }
        // Wiki 问答浮层（世界内、无 Screen）：画完整面板，保证面板打开期间 UI 始终一致
        if (mc.screen == null) {
            int mx = (int) (mc.mouseHandler.xpos() * mc.getWindow().getGuiScaledWidth()
                    / mc.getWindow().getScreenWidth());
            int my = (int) (mc.mouseHandler.ypos() * mc.getWindow().getGuiScaledHeight()
                    / mc.getWindow().getScreenHeight());
            com.tongyongfanyi.config.WikiQaScreen.drawFloating(
                    graphics, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(),
                    mx, my, partialTick, true);
        }
    }

    private static Component statusLine(ModConfig config, TranslationManager manager) {
        if (config != null && !config.enabled) {
            return Component.literal("翻译: ").append(Component.literal("已关闭").withStyle(ChatFormatting.GRAY));
        }
        int busy = manager == null ? 0 : manager.busyCount();
        return switch (BundledRuntime.state()) {
            case READY -> BundledRuntime.released()
                    ? Component.literal("翻译: ")
                            .append(Component.literal(BundledRuntime.modelLabel()))
                            .append(Component.literal(" 显存已释放（闲置，下次翻译自动加载）")
                                    .withStyle(ChatFormatting.GRAY))
                    : Component.literal("翻译: ")
                            .append(Component.literal(BundledRuntime.modelLabel()))
                            .append(busy > 0
                                    ? Component.literal(" §e正在翻译" + (busy > 1 ? " (" + busy + ")" : "") + "…")
                                            .withStyle(ChatFormatting.YELLOW)
                                    : Component.literal(" 空闲").withStyle(ChatFormatting.GRAY));
            case PREPARING -> Component.literal("翻译: ")
                    .append(Component.literal("启动中").withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal(BundledRuntime.percent() >= 0
                            ? " " + BundledRuntime.percent() + "%" : "…").withStyle(ChatFormatting.GRAY));
            case FAILED -> Component.literal("翻译: ")
                    .append(Component.literal("启动失败（/tyfy status 看原因）").withStyle(ChatFormatting.RED));
            default -> Component.literal("翻译: ")
                    .append(Component.literal("未启动").withStyle(ChatFormatting.GRAY));
        };
    }
}
