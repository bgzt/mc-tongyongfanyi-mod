package com.tongyongfanyi.mixin;

import com.tongyongfanyi.wiki.FullFrameCapture;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 GUI 全部绘制完成后抓「含 UI 的完整画面」给框选截图用（1.19.2 版）。
 *
 * <p>1.19.2 没有 26.x 的 {@code GuiRenderer.endFrame()}；本版的绘制顺序是
 * {@code GameRenderer.render}：renderLevel（世界）→ Gui.render（HUD）→ screen.render（界面）。
 * 所以挂在 {@code GameRenderer.render} 的 RETURN 上，此刻世界 + HUD + 界面都已画进
 * mainRenderTarget，正好对应 26.x 的 endFrame 时机。
 */
@Mixin(GameRenderer.class)
public abstract class FullFrameCaptureMixin {
    @Inject(method = "render", at = @At("RETURN"))
    private void tyfy$captureFullFrame(float partialTicks, long nanoTime, boolean renderWorldIn, CallbackInfo ci) {
        FullFrameCapture.onFrameDone();
    }
}
