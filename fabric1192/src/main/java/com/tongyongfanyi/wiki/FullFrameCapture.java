package com.tongyongfanyi.wiki;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 「含 UI 的完整游戏帧」抓取：给框选截图用。
 *
 * <p>和 {@link ScreenCapture}（只截纯世界、在 GUI 之前）不同，这个在
 * {@code GuiRenderer.endFrame()} 之后读 {@code mainRenderTarget}——此刻世界 + HUD +
 * 物品栏/JEI 等所有 UI 都已画进同一个 framebuffer，读到的就是玩家眼前看到的完整画面。
 *
 * <p>1.6.22 / 1.6.23 用的就是这套（request → 下一帧 endFrame TAIL 抓帧），框选识图正常；
 * 1.6.24 引入冻结帧后画面全黑，1.6.26 试过在按键当刻直接抓仍然黑（真凶是 DynamicTexture
 * + blit 渲染不可靠），所以回退到这套验证过的方式，预览缩略图改用 fill 像素块绘制。
 *
 * <p>平时零开销：只有 {@link #request()} 放了一个待处理 future 时，注入的 mixin 才真的读帧。
 */
public final class FullFrameCapture {
    private static final Logger LOGGER = LoggerFactory.getLogger("tongyongfanyi-wiki");

    /** 待处理请求：下一帧 GUI 渲染完成后由 mixin 消费 */
    private static final AtomicReference<CompletableFuture<NativeImage>> PENDING = new AtomicReference<>();

    private FullFrameCapture() {
    }

    /** 请求一次完整帧，返回 NativeImage（含 UI）；调用方负责 close。超时返回 null。 */
    public static CompletableFuture<NativeImage> request() {
        CompletableFuture<NativeImage> future = new CompletableFuture<>();
        PENDING.set(future);
        CompletableFuture<NativeImage> guarded = new CompletableFuture<>();
        future.orTimeout(3, TimeUnit.SECONDS).whenComplete((v, err) -> {
            if (!guarded.isDone()) {
                guarded.complete(v);
            }
        });
        return guarded;
    }

    /**
     * 由 {@code FullFrameCaptureMixin} 在 GuiRenderer.endFrame() 的 TAIL 调用。
     * 此刻 framebuffer 是含 UI 的完整画面。
     */
    public static void onFrameDone() {
        CompletableFuture<NativeImage> future = PENDING.getAndSet(null);
        if (future == null || future.isDone()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            future.complete(null);
            return;
        }
        try {
            // 1.19.2 的 Screenshot.takeScreenshot 是同步返回 NativeImage 的
            NativeImage image = Screenshot.takeScreenshot(mc.getMainRenderTarget());
            if (isAllBlack(image)) {
                LOGGER.info("完整帧抓取得到空/全黑画面（渲染时机问题），放弃本次框选");
                if (image != null) {
                    image.close();
                }
                future.complete(null);
            } else {
                future.complete(image);
            }
        } catch (Exception e) {
            LOGGER.info("完整帧抓取失败：{}", e.toString());
            future.complete(null);
        }
    }

    /** 判空：采样若干像素，非黑像素不足 10% 视为空帧（避免裁出黑图/黑预览） */
    private static boolean isAllBlack(NativeImage img) {
        if (img == null) {
            return true;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        if (w < 4 || h < 4) {
            return true;
        }
        int stepX = Math.max(1, w / 32);
        int stepY = Math.max(1, h / 32);
        int total = 0, nonBlack = 0;
        for (int y = 1; y < h; y += stepY) {
            for (int x = 1; x < w; x += stepX) {
                int c = com.tongyongfanyi.compat.Images.argb(img, x, y);
                total++;
                if ((c & 0x00FFFFFF) != 0 || (c >>> 24) < 8) {
                    nonBlack++;
                }
            }
        }
        if (total == 0) {
            return true;
        }
        return nonBlack * 10 < total;
    }
}
