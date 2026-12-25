package com.tongyongfanyi.config;





import com.mojang.blaze3d.vertex.PoseStack;
import com.tongyongfanyi.compat.Gfx;
import com.tongyongfanyi.compat.MouseButtonEvent;
import com.tongyongfanyi.compat.FyButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Wiki 面板拖拽定位界面：画面里放一个模拟面板，玩家像拖普通窗口一样——
 * 按住面板内部移动位置，按住四边/四角改变大小。点「确定」把左上角像素坐标、
 * 宽度和高度比例一起存进配置；快捷键打开时面板就固定成这个位置和大小。
 *
 * <p>坐标按录制时的分辨率保存，实际打开时按当前窗口比例缩放（见 {@link WikiQaScreen}）。
 */
public class WikiQaPositionScreen extends Screen {
    private static final int PAD = 8;
    private static final int TITLE_H = 16;
    /** 判定为「拖边框」的像素容差 */
    private static final int EDGE = 6;
    private static final int MIN_W = 240;
    private static final int MIN_H = 160;
    /** 底部按钮区留白，面板下沿不能压到按钮 */
    private static final int BOTTOM_RESERVE = 42;

    private final Screen parent;
    private final ModConfig config;
    private final ConfigManager configManager;

    private int panelW, panelH;
    private int x, y;
    /** 移动模式 */
    private boolean dragging;
    private double grabX, grabY;
    /** 缩放模式：被按住的边/角 */
    private boolean resizing;
    private boolean rzLeft, rzRight, rzTop, rzBottom;

    public WikiQaPositionScreen(ModConfig config, ConfigManager configManager, Screen parent) {
        super(Component.literal(I18n.t("wikiqa.pos.title")));
        this.config = config;
        this.configManager = configManager;
        this.parent = parent;
    }

    @Override
    protected void init() {
        super.init();
        panelW = Math.max(MIN_W, Math.min(config.wikiQaWidth, width - 16));
        double ratio = config.wikiQaHeightRatio;
        if (ratio < 0.3 || ratio > 0.9) {
            ratio = 0.52;
        }
        panelH = Math.max(MIN_H, (int) (height * ratio));
        panelH = Math.min(panelH, height - BOTTOM_RESERVE);

        // 初始位置：已有拖拽坐标就用它（按比例），否则按默认角
        if (config.wikiQaPosX >= 0 && config.wikiQaPosY >= 0
                && config.wikiQaPosScreenW > 0 && config.wikiQaPosScreenH > 0) {
            x = (int) Math.round((double) config.wikiQaPosX * width / config.wikiQaPosScreenW);
            y = (int) Math.round((double) config.wikiQaPosY * height / config.wikiQaPosScreenH);
        } else {
            int margin = Math.max(2, Math.min(config.wikiQaMargin, 40));
            int corner = config.wikiQaCorner < 0 || config.wikiQaCorner > 3 ? 1 : config.wikiQaCorner;
            x = (corner == 1 || corner == 3) ? width - panelW - margin : margin;
            y = (corner >= 2) ? height - panelH - BOTTOM_RESERVE - margin : margin;
        }
        clamp();

        int btnY = height - 30;
        int cx = width / 2;
        addRenderableWidget(FyButton.builder(I18n.c("wikiqa.pos.confirm"), btn -> confirm())
                .bounds(cx - 150, btnY, 96, 20).build());
        addRenderableWidget(FyButton.builder(I18n.c("wikiqa.pos.reset"), btn -> {
            config.wikiQaPosX = -1;
            config.wikiQaPosY = -1;
            config.wikiQaWidth = 340;
            config.wikiQaHeightRatio = 0.52;
            panelW = Math.max(MIN_W, Math.min(config.wikiQaWidth, width - 16));
            panelH = Math.max(MIN_H, (int) (height * 0.52));
            panelH = Math.min(panelH, height - BOTTOM_RESERVE);
            int margin = Math.max(2, Math.min(config.wikiQaMargin, 40));
            int corner = config.wikiQaCorner < 0 || config.wikiQaCorner > 3 ? 1 : config.wikiQaCorner;
            x = (corner == 1 || corner == 3) ? width - panelW - margin : margin;
            y = (corner >= 2) ? height - panelH - BOTTOM_RESERVE - margin : margin;
            clamp();
        }).bounds(cx - 48, btnY, 96, 20).build());
        addRenderableWidget(FyButton.builder(I18n.c("button.done"), btn -> onClose())
                .bounds(cx + 54, btnY, 96, 20).build());
    }

    private void clamp() {
        panelW = Math.max(MIN_W, Math.min(panelW, width - 4));
        panelH = Math.max(MIN_H, Math.min(panelH, height - BOTTOM_RESERVE));
        x = Math.max(2, Math.min(x, width - panelW - 2));
        y = Math.max(2, Math.min(y, height - panelH - BOTTOM_RESERVE));
    }

    private void confirm() {
        config.wikiQaPosX = x;
        config.wikiQaPosY = y;
        config.wikiQaPosScreenW = width;
        config.wikiQaPosScreenH = height;
        // 把拖出来的大小也存回去：宽度存像素，高度存占屏幕的比例
        config.wikiQaWidth = panelW;
        double ratio = (double) panelH / height;
        config.wikiQaHeightRatio = Math.max(0.3, Math.min(0.9, ratio));
        configManager.save(config);
        onClose();
    }

    @Override
    public void renderBackground(PoseStack pose) {
        if (minecraft != null && minecraft.level != null) {
            new Gfx(pose, this).fill(0, 0, width, height, 0x60000000);
        } else {
            super.renderBackground(pose);
        }
    }

    @Override
    public void render(PoseStack pose, int mouseX, int mouseY, float delta) {
        Gfx g = new Gfx(pose, this);
        this.renderBackground(pose);
        super.render(pose, mouseX, mouseY, delta);
        g.centeredText(font, I18n.t("wikiqa.pos.hint"), width / 2, 6, 0xFFFFFFFF);
        g.centeredText(font, I18n.t("wikiqa.pos.resize"), width / 2, 18, 0xFFA0D0FF);

        int x2 = x + panelW;
        int y2 = y + panelH;
        // 模拟面板
        g.fill(x, y, x2, y2, 0xEE14161C);
        g.fill(x, y, x2, y + 1, 0xFF6070C0);
        g.fill(x, y2 - 1, x2, y2, 0xFF6070C0);
        g.fill(x, y, x + 1, y2, 0xFF6070C0);
        g.fill(x2 - 1, y, x2, y2, 0xFF6070C0);
        g.text(font, I18n.t("wikiqa.title"), x + PAD, y + PAD, 0xFFA0D0FF);
        g.text(font, I18n.t("wikiqa.pos.drag"), x + PAD, y + PAD + TITLE_H + 4, 0xFF808080);

        // 四角把手：拖动改大小（和普通窗口一样）
        int h = 12;
        g.fill(x, y, x + h, y + 3, 0xFF9AB0FF);
        g.fill(x, y, x + 3, y + h, 0xFF9AB0FF);
        g.fill(x2 - h, y, x2, y + 3, 0xFF9AB0FF);
        g.fill(x2 - 3, y, x2, y + h, 0xFF9AB0FF);
        g.fill(x, y2 - 3, x + h, y2, 0xFF9AB0FF);
        g.fill(x, y2 - h, x + 3, y2, 0xFF9AB0FF);
        g.fill(x2 - h, y2 - 3, x2, y2, 0xFF9AB0FF);
        g.fill(x2 - 3, y2 - h, x2, y2, 0xFF9AB0FF);
        // 四边中点把手
        g.fill(x2 / 2 + x / 2 - 12, y - 1, x2 / 2 + x / 2 + 12, y + 1, 0xFF6070C0);
        g.fill(x2 / 2 + x / 2 - 12, y2 - 1, x2 / 2 + x / 2 + 12, y2 + 1, 0xFF6070C0);
        g.fill(x - 1, (y + y2) / 2 - 12, x + 1, (y + y2) / 2 + 12, 0xFF6070C0);
        g.fill(x2 - 1, (y + y2) / 2 - 12, x2 + 1, (y + y2) / 2 + 12, 0xFF6070C0);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        MouseButtonEvent event = new MouseButtonEvent(mouseX, mouseY, button);
        double mx = event.x();
        double my = event.y();
        // 先看是不是按在边框上（含角落）：像窗口一样改大小
        boolean nearLeft = Math.abs(mx - x) <= EDGE;
        boolean nearRight = Math.abs(mx - (x + panelW)) <= EDGE;
        boolean nearTop = Math.abs(my - y) <= EDGE;
        boolean nearBottom = Math.abs(my - (y + panelH)) <= EDGE;
        boolean inBandX = mx >= x - EDGE && mx <= x + panelW + EDGE;
        boolean inBandY = my >= y - EDGE && my <= y + panelH + EDGE;
        if (inBandX && inBandY && (nearLeft || nearRight || nearTop || nearBottom)) {
            resizing = true;
            rzLeft = nearLeft;
            rzRight = nearRight;
            rzTop = nearTop;
            rzBottom = nearBottom;
            return true;
        }
        // 否则按在面板内部：移动位置
        if (mx >= x && mx <= x + panelW && my >= y && my <= y + panelH) {
            dragging = true;
            grabX = mx - x;
            grabY = my - y;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        MouseButtonEvent event = new MouseButtonEvent(mouseX, mouseY, button);
        double mx = event.x();
        double my = event.y();
        if (resizing) {
            int left = x;
            int top = y;
            int right = x + panelW;
            int bottom = y + panelH;
            if (rzLeft) {
                left = (int) Math.max(2, Math.min(mx, right - MIN_W));
            }
            if (rzRight) {
                right = (int) Math.min(width - 2, Math.max(mx, left + MIN_W));
            }
            if (rzTop) {
                top = (int) Math.max(2, Math.min(my, bottom - MIN_H));
            }
            if (rzBottom) {
                bottom = (int) Math.min(height - BOTTOM_RESERVE, Math.max(my, top + MIN_H));
            }
            x = left;
            y = top;
            panelW = right - left;
            panelH = bottom - top;
            return true;
        }
        if (dragging) {
            x = (int) (mx - grabX);
            y = (int) (my - grabY);
            clamp();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        MouseButtonEvent event = new MouseButtonEvent(mouseX, mouseY, button);
        if (resizing || dragging) {
            resizing = false;
            dragging = false;
            rzLeft = rzRight = rzTop = rzBottom = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void onClose() {
        if (parent != null && minecraft != null) {
            minecraft.setScreen(parent);
        } else {
            super.onClose();
        }
    }
}
