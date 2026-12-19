package com.tongyongfanyi.mixin;

import com.tongyongfanyi.wiki.FullFrameCapture;
import net.minecraft.client.gui.render.GuiRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 GUI 全部绘制完成后（endFrame）抓「含 UI 的完整画面」给框选截图用。
 *
 * <p>和 WorldCaptureMixin（世界阶段、只截纯 3D）互补：这个要在 GUI 之后，
 * 才能把物品栏/JEI/文字都截进去。平时没请求时 onFrameDone 立即返回，零开销。
 *
 * <p>1.6.22/1.6.23 的框选截图就是这个流程（鼠标松开时 request → 下一帧这里抓帧），
 * 实测正常；后来引入了冻结抓帧方案又回退，恢复本 mixin。
 */
@Mixin(GuiRenderer.class)
public abstract class FullFrameCaptureMixin {
    @Inject(method = "endFrame", at = @At("TAIL"))
    private void tyfy$captureFullFrame(CallbackInfo ci) {
        FullFrameCapture.onFrameDone();
    }
}
