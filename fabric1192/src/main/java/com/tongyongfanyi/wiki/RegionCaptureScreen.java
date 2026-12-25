package com.tongyongfanyi.wiki;





import com.mojang.blaze3d.vertex.PoseStack;
import com.tongyongfanyi.compat.Gfx;
import com.tongyongfanyi.compat.KeyEvent;
import com.tongyongfanyi.compat.MouseButtonEvent;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.function.Consumer;

/**
 * Windows 式框选截图：屏幕压暗，玩家拖拽画一块矩形，松开后把这一块（含物品栏/JEI 等 UI）
 * 截下来交给视觉模型识别。
 *
 * <p><b>为什么不画"冻结的静态图"</b>：26.x 上 DynamicTexture + {@code g.blit(Identifier)}
 * 渲染不可靠（冻结帧铺出来全黑 / 预览成棕色块，1.6.24~1.6.26 实测）。这里用半透明遮罩
 * 盖住实时画面——Minecraft 的 Screen 打开时游戏世界仍在下面渲染，框选区外压暗、框内透明
 * 露出真实画面（只用稳定的 fill / text API），视觉上等同"停在这一帧框选"。
 *
 * <p>松开时抓一帧含 UI 画面（{@link FullFrameCapture}，在 GuiRenderer.endFrame 之后抓），
 * 按 GUI 坐标→framebuffer 坐标比例裁剪出框选区域，转 base64 回调。
 */
public final class RegionCaptureScreen extends Screen {
    private static final Logger LOGGER = LoggerFactory.getLogger("tongyongfanyi-wiki");

    /** 框选完成回调：base64 PNG（无 data: 前缀），取消时为 null */
    private final Consumer<String> onCapture;
    private final Screen back;

    private boolean selecting;
    private int startX, startY, curX, curY;
    private boolean done;   // 已触发回调，防止重复

    public RegionCaptureScreen(Screen back, Consumer<String> onCapture) {
        super(Component.literal("框选截图"));
        this.back = back;
        this.onCapture = onCapture;
    }

    @Override
    protected void init() {
        super.init();
        selecting = false;
        done = false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;   // 世界继续渲染，画面才是"当前这一帧"
    }

    @Override
    public void render(PoseStack pose, int mouseX, int mouseY, float delta) {
        Gfx g = new Gfx(pose, this);
        super.render(pose, mouseX, mouseY, delta);
        int sx = Math.min(startX, curX);
        int sy = Math.min(startY, curY);
        int ex = Math.max(startX, curX);
        int ey = Math.max(startY, curY);
        int MASK = 0xAA000000;
        // 框选区外压暗（四条矩形），框内透明露出真实游戏画面
        g.fill(0, 0, width, Math.max(0, sy), MASK);
        g.fill(0, ey, width, height, MASK);
        g.fill(0, sy, Math.max(0, sx), ey, MASK);
        g.fill(ex, sy, width, ey, MASK);
        // 框选矩形边框
        if (selecting || sx != ex || sy != ey) {
            g.fill(sx, sy, ex, Math.min(sy + 1, height), 0xFF50D0FF);
            g.fill(sx, ey - 1, ex, ey, 0xFF50D0FF);
            g.fill(sx, sy, Math.min(sx + 1, width), ey, 0xFF50D0FF);
            g.fill(ex - 1, sy, ex, ey, 0xFF50D0FF);
        }
        int tx = Math.min(width - 200, Math.max(4, sx));
        int ty = Math.max(0, sy - 12);
        String hint = selecting
                ? (ex - sx) + " x " + (ey - sy) + "  ·  松开截图"
                : "拖拽框选要识别的区域  ·  Esc 取消";
        g.text(font, hint, tx, ty, 0xFFA0D0FF);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        MouseButtonEvent event = new MouseButtonEvent(mouseX, mouseY, button);
        if (event.button() != 0) {
            return false;
        }
        selecting = true;
        startX = curX = (int) event.x();
        startY = curY = (int) event.y();
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        MouseButtonEvent event = new MouseButtonEvent(mouseX, mouseY, button);
        if (!selecting) {
            return false;
        }
        curX = (int) event.x();
        curY = (int) event.y();
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        MouseButtonEvent event = new MouseButtonEvent(mouseX, mouseY, button);
        if (!selecting) {
            return false;
        }
        selecting = false;
        curX = Math.max(0, Math.min(width, (int) event.x()));
        curY = Math.max(0, Math.min(height, (int) event.y()));
        startX = Math.max(0, Math.min(width, startX));
        startY = Math.max(0, Math.min(height, startY));
        int sx = Math.min(startX, curX);
        int sy = Math.min(startY, curY);
        int sw = Math.abs(curX - startX);
        int sh = Math.abs(curY - startY);
        if (sw < 8 || sh < 8) {
            cancel();   // 框太小，当取消
            return true;
        }
        captureRegion(sx, sy, sw, sh);
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        KeyEvent event = new KeyEvent(keyCode, scanCode, modifiers);
        if (event.isEscape()) {
            cancel();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void cancel() {
        if (done) {
            return;
        }
        done = true;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.setScreen(back);
        }
        onCapture.accept(null);
    }

    /** 抓一帧含 UI 画面 → 按比例裁剪框选区 → base64 回调 */
    private void captureRegion(int sx, int sy, int sw, int sh) {
        if (done) {
            return;
        }
        done = true;
        Minecraft mc = Minecraft.getInstance();
        FullFrameCapture.request().thenAccept(image -> {
            try {
                if (mc != null) {
                    mc.execute(() -> mc.setScreen(back));   // 先关掉遮罩界面
                }
                if (image == null) {
                    onCapture.accept(null);
                    return;
                }
                // GUI 坐标 → framebuffer 坐标
                double scaleX = (double) image.getWidth() / Math.max(1, width);
                double scaleY = (double) image.getHeight() / Math.max(1, height);
                int px = Math.max(0, (int) Math.round(sx * scaleX));
                int py = Math.max(0, (int) Math.round(sy * scaleY));
                int pw = Math.min(image.getWidth() - px, Math.max(1, (int) Math.round(sw * scaleX)));
                int ph = Math.min(image.getHeight() - py, Math.max(1, (int) Math.round(sh * scaleY)));
                NativeImage crop = new NativeImage(pw, ph, false);
                try {
                    // copyRect 的 this 是源、参数是目标：从整帧的 (px,py) 拷到 crop 的 (0,0)
                    for (int yy = 0; yy < ph; yy++) {
                        for (int xx = 0; xx < pw; xx++) {
                            crop.setPixelRGBA(xx, yy, image.getPixelRGBA(px + xx, py + yy));
                        }
                    }
                    String base64 = toBase64(crop);
                    onCapture.accept(base64);
                } finally {
                    crop.close();
                    image.close();
                }
            } catch (Exception e) {
                LOGGER.info("框选截图处理失败：{}", e.toString());
                onCapture.accept(null);
            }
        });
    }

    private static String toBase64(NativeImage img) {
        Path tmp = null;
        try {
            tmp = Files.createTempFile("tyfy-region-", ".png");
            img.writeToFile(tmp);
            return Base64.getEncoder().encodeToString(Files.readAllBytes(tmp));
        } catch (Exception e) {
            LOGGER.info("框选截图编码失败：{}", e.toString());
            return null;
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (Exception ignored) {
                }
            }
        }
    }
}
