package com.tongyongfanyi.wiki;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 游戏世界截图 → base64（给视觉模型）。
 *
 * <p><b>只截游戏画面，不含任何 UI</b>：{@link WorldCaptureMixin} 在
 * {@code GameRenderer.extract} 的原版世界截图时机调用 {@link #onWorldFrame()}——
 * 此刻渲染目标里只有 3D 世界，HUD、Wiki 面板、Skyblocker/JEI 等所有模组 UI 都还没绘制。
 * 所以不需要隐藏面板，也不会把别的模组界面截进去。
 */
public final class ScreenCapture {
    private static final Logger LOGGER = LoggerFactory.getLogger("tongyongfanyi-wiki");
    /** 视觉模型不需要原分辨率：最长边缩到 1280，省 token、加快识别 */
    private static final int MAX_EDGE = 1280;

    /** 待处理的截图请求：下一帧世界渲染完成后由 mixin 消费 */
    private static final AtomicReference<CompletableFuture<String>> PENDING = new AtomicReference<>();

    private ScreenCapture() {
    }

    /** 请求一次纯游戏画面截图，返回 PNG 的 base64（不含 data: 前缀）；失败返回 null */
    public static CompletableFuture<String> capture() {
        CompletableFuture<String> future = new CompletableFuture<>();
        PENDING.set(future);
        // 保险：若某一帧渲染没走到 onWorldFrame（例如界面状态特殊、或游戏暂停），
        // 不能让识图永久卡在等 future。超时返回 null，调用方退化到 OCR 文字。
        java.util.concurrent.CompletableFuture<String> guarded = new CompletableFuture<>();
        future.orTimeout(3, java.util.concurrent.TimeUnit.SECONDS).whenComplete((v, err) -> {
            if (!guarded.isDone()) {
                guarded.complete(v);
            }
        });
        return guarded;
    }

    /**
     * 由 {@link WorldCaptureMixin} 每帧在世界渲染后调用。有待处理请求就截图。
     * <b>本方法运行在渲染线程、且正处于世界帧渲染中</b>，此时读 framebuffer 得到纯世界画面。
     */
    public static void onWorldFrame() {
        CompletableFuture<String> future = PENDING.getAndSet(null);
        if (future == null || future.isDone()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            future.complete(null);
            return;
        }
        try {
            Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> {
                Path tmp = null;
                try {
                    NativeImage scaled = scaleDown(image);
                    try {
                        tmp = Files.createTempFile("tyfy-vision-", ".png");
                        scaled.writeToFile(tmp);
                        byte[] png = Files.readAllBytes(tmp);
                        future.complete(Base64.getEncoder().encodeToString(png));
                    } finally {
                        scaled.close();
                    }
                } catch (Exception e) {
                    LOGGER.info("截图处理失败：{}", e.toString());
                    future.complete(null);
                } finally {
                    if (tmp != null) {
                        try {
                            Files.deleteIfExists(tmp);
                        } catch (Exception ignored) {
                        }
                    }
                }
            });
        } catch (Exception e) {
            LOGGER.info("截图失败：{}", e.toString());
            future.complete(null);
        }
    }

    /** 最长边超过上限时等比缩小；否则原样复制一份（调用方负责 close） */
    private static NativeImage scaleDown(NativeImage src) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= MAX_EDGE && h <= MAX_EDGE) {
            NativeImage copy = new NativeImage(w, h, false);
            copy.copyFrom(src);
            return copy;
        }
        double ratio = (double) MAX_EDGE / Math.max(w, h);
        int nw = Math.max(1, (int) (w * ratio));
        int nh = Math.max(1, (int) (h * ratio));
        NativeImage out = new NativeImage(nw, nh, false);
        src.resizeSubRectTo(0, 0, w, h, out);
        return out;
    }
}
