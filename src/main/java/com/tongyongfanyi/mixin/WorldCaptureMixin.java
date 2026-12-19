package com.tongyongfanyi.mixin;

import com.tongyongfanyi.wiki.ScreenCapture;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在世界绘制完成后、GUI 绘制之前抓取纯游戏画面（不含任何 GUI/HUD/模组 UI）。
 *
 * <p>26.2/26.3 的 {@code GameRenderer.render()} 顺序是：
 * renderLevel（绘制世界）→ tryTakeScreenshotIfNeeded（原版 F2 世界截图就在这里）
 * → GuiRenderer.render（绘制 GUI）。
 *
 * <p>注入到 {@code tryTakeScreenshotIfNeeded()} 的 TAIL，正是原版截图同一时机：
 * 此刻 framebuffer 里只有世界、且还没被 GUI 阶段清屏/切换。之前注入
 * {@code GuiRenderer.render()} 的 HEAD 虽然也在 GUI 之前，但那时渲染目标已进入
 * GUI 提取阶段，读到的 framebuffer 是空的 → 玩家看到「按 I 黑一下屏」。
 *
 * <p>为什么注入方法自身 TAIL，不用 {@code @At(INVOKE, target=...)}：后者运行时符号匹配
 * 失败（Scanned 0 target(s)，启动即崩）。注入方法自身不依赖符号引用，双版本稳定。
 */
@Mixin(GameRenderer.class)
public abstract class WorldCaptureMixin {
    @Inject(method = "tryTakeScreenshotIfNeeded", at = @At("TAIL"))
    private void tyfy$captureWorld(CallbackInfo ci) {
        ScreenCapture.onWorldFrame();
    }
}
