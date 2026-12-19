package com.tongyongfanyi.config;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;

/**
 * 轻量下拉选择控件。
 *
 * <p>MC 26.3 没有原生 Dropdown，而设置页的语言有 25 项，用 CycleButton 要点几十次才能切到，
 * 因此做一个「按钮 + 弹出列表」的组合：
 * <ul>
 *   <li>按钮本体继承 {@link Button}，外观、点击音、可访问性都沿用原版；</li>
 *   <li>弹出列表不占控件矩形，由宿主 {@link BaseSettingsScreen} 在全部控件之后统一绘制，
 *       保证盖在其它控件之上（26.2 起 GUI 是 extract-render-state 模型，控件只画自己矩形内）；</li>
 *   <li>点击 / 滚轮事件也由宿主 Screen 先转交给本控件处理，列表之外的点击照常落到别的控件。</li>
 * </ul>
 *
 * @param <T> 选项值类型（设置页里是语言 id 字符串）
 */
public class DropdownWidget<T> extends Button {
    private static final int ROW_H = 16;
    private static final int VISIBLE = 10;
    private static final int PAD = 3;

    private final BaseSettingsScreen host;
    private final List<T> values;
    private final List<String> labels;
    private final Consumer<T> onChange;
    /** 按钮上显示的标题前缀（如「CPU 线程数：」），下拉列表项仍是纯值；null/空表示不加 */
    private String buttonPrefix = "";
    private int selected;
    /** 弹出列表的第一个可见项索引（滚动位置） */
    private int first;
    private boolean open;

    public DropdownWidget(int x, int y, int w, int h, Component message,
                          List<T> values, List<String> labels, int selected,
                          Consumer<T> onChange, BaseSettingsScreen host) {
        super(x, y, w, h, message, b -> { }, DEFAULT_NARRATION);
        this.values = values;
        this.labels = labels;
        this.selected = clampIndex(selected);
        this.onChange = onChange;
        this.host = host;
    }

    /** 设置按钮文字前缀，并立即刷新当前显示 */
    public void setButtonPrefix(String prefix) {
        this.buttonPrefix = prefix == null ? "" : prefix;
        refreshMessage();
    }

    /** 按钮文字 = 前缀 + 当前选中项的显示名；列表项保持纯值，不会一两行放不下 */
    private void refreshMessage() {
        if (!labels.isEmpty()) {
            setMessage(Component.literal(buttonPrefix + labels.get(clampIndex(selected))));
        }
    }

    private int clampIndex(int i) {
        return values.isEmpty() ? 0 : Math.max(0, Math.min(values.size() - 1, i));
    }

    private int visibleCount() {
        return Math.min(VISIBLE, values.size());
    }

    /** 26.3 里 Button 是抽象类：照原版 Button.Plain 那样画默认底图 + 文字 */
    @Override
    protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        extractDefaultSprite(g);
        extractDefaultLabel(g.textRendererForWidget(this,
                GuiGraphicsExtractor.HoveredTextEffects.NONE));
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        super.onClick(event, doubleClick);   // 保留原版按钮点击音
        if (!values.isEmpty()) {
            host.onDropdownToggled(this);
        }
    }

    public boolean isOpen() {
        return open;
    }

    public void setOpen(boolean value) {
        open = value;
        if (value) {
            // 打开时让当前项尽量居中，省得每次都要滚
            first = Math.max(0, Math.min(selected - VISIBLE / 2, values.size() - visibleCount()));
        }
    }

    public void close() {
        open = false;
    }

    private void selectIndex(int index) {
        int i = clampIndex(index);
        open = false;
        if (i == selected) {
            return;
        }
        selected = i;
        refreshMessage();
        onChange.accept(values.get(i));
    }

    /** 弹出列表的左上角 y：优先向下，底部空间不够就翻到按钮上方 */
    private int listY(int screenHeight) {
        int height = listHeight();
        int below = getY() + getHeight() + 2;
        // 给底部固定的「完成」按钮留位，别让最后一项被盖住
        if (below + height <= screenHeight - 38) {
            return below;
        }
        return Math.max(2, getY() - 2 - height);
    }

    private int listHeight() {
        return visibleCount() * ROW_H + PAD * 2;
    }

    /** 由宿主 Screen 在全部控件绘制完成后调用，把弹出列表盖在最上层 */
    public void extractOverlay(GuiGraphicsExtractor g, Font font, int screenHeight,
                               int mouseX, int mouseY) {
        if (!open || values.isEmpty()) {
            return;
        }
        int x = getX();
        int y = listY(screenHeight);
        int w = getWidth();
        int h = listHeight();
        int count = visibleCount();

        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF000000);
        g.fill(x, y, x + w, y + h, 0xFF2B2B2B);

        int maxFirst = Math.max(0, values.size() - count);
        first = Math.max(0, Math.min(first, maxFirst));
        for (int row = 0; row < count; row++) {
            int index = first + row;
            if (index >= values.size()) {
                break;
            }
            int ry = y + PAD + row * ROW_H;
            boolean hovered = mouseX >= x && mouseX < x + w && mouseY >= ry && mouseY < ry + ROW_H;
            if (hovered || index == selected) {
                g.fill(x + 1, ry, x + w - 1, ry + ROW_H,
                        index == selected ? 0xFF3B5A80 : 0xFF3A3A3A);
            }
            g.text(font, labels.get(index), x + PAD + 2, ry + 3, 0xFFFFFFFF);
        }

        // 选项超过一屏时给个简易滚动条，让玩家知道还能往下翻
        if (values.size() > count) {
            int sbX = x + w - 4;
            int trackTop = y + PAD;
            int trackH = h - PAD * 2;
            int thumbH = Math.max(10, trackH * count / values.size());
            int thumbY = trackTop + (trackH - thumbH) * first / maxFirst;
            g.fill(sbX - 1, trackTop, sbX + 2, trackTop + trackH, 0x40808080);
            g.fill(sbX - 1, thumbY, sbX + 2, thumbY + thumbH, 0xFFC0C0C0);
        }
    }

    /**
     * 点击弹出列表：落在列表内就选中对应项并返回 true（调用方应吞掉这次点击）。
     * 落在列表外返回 false，交给宿主继续处理。
     */
    public boolean handleOverlayClick(double mouseX, double mouseY, int screenHeight) {
        if (!open) {
            return false;
        }
        int x = getX();
        int y = listY(screenHeight);
        int w = getWidth();
        int h = listHeight();
        if (mouseX < x || mouseX >= x + w || mouseY < y || mouseY >= y + h) {
            return false;
        }
        int row = (int) ((mouseY - y - PAD) / ROW_H);
        if (row < 0 || row >= visibleCount()) {
            return true;
        }
        int index = first + row;
        if (index < values.size()) {
            selectIndex(index);
        }
        return true;
    }

    /** 鼠标停在弹出列表上时滚动它；不在列表上则返回 false，页面照常滚动 */
    public boolean handleOverlayScroll(double amount, double mouseX, double mouseY, int screenHeight) {
        if (!open || values.isEmpty()) {
            return false;
        }
        int x = getX();
        int y = listY(screenHeight);
        int w = getWidth();
        int h = listHeight();
        if (mouseX < x || mouseX >= x + w || mouseY < y || mouseY >= y + h) {
            return false;
        }
        int maxFirst = Math.max(0, values.size() - visibleCount());
        // MC 的 verticalAmount 向下滚是 -1，往下滚要显示后面的项 -> first 增大
        first = Math.max(0, Math.min(first - (int) Math.round(amount), maxFirst));
        return true;
    }
}
