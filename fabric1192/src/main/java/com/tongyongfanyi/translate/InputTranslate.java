package com.tongyongfanyi.translate;


import com.tongyongfanyi.compat.Gfx;
import com.tongyongfanyi.config.I18n;
import com.tongyongfanyi.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 输入翻译：打字时在光标旁实时显示译文；确认发送时把译文交给服务端。
 *
 * <p>默认关闭（{@link ModConfig#inputTranslateEnabled}），关闭时本类完全不插手，
 * 输入什么就发什么。开启后流程：
 * <ol>
 *   <li>每帧取当前聚焦的 {@link EditBox}，内容变化后防抖 250ms；</li>
 *   <li>中文先用 {@link Glossary#reverseReplace(String)} 做词表反查，再按子页面设置的
 *       源/目标语言送模型；</li>
 *   <li>结果画在光标旁（上方优先，放不下挪下方），确认发送时如译文还没好就等最多 3 秒。</li>
 * </ol>
 */
public final class InputTranslate {
    private static final Logger LOGGER = LoggerFactory.getLogger("tongyongfanyi-input");
    private static final InputTranslate INSTANCE = new InputTranslate();

    public static InputTranslate get() {
        return INSTANCE;
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tongyongfanyi-input-translate");
        t.setDaemon(true);
        return t;
    });

    private ModConfig config;
    private TranslationManager manager;

    /** 当前跟踪的输入框与内容 */
    private Screen screen;
    private EditBox box;
    private String text = "";
    private String preview = "";
    private long lastChangeAt;
    private boolean pending;
    private final AtomicLong seq = new AtomicLong();

    /** 气泡在屏幕上的命中矩形 {x, y, w, h}，供点击替换用；null 表示当前没有可点气泡 */
    private int[] hitBox;
    /** 玩家点气泡替换后输入框里的译文：这段已是最终内容，确认时不再翻译 */
    private String appliedText;

    /** 等待译文的发送请求：future 唯一标识一次发送，超时用原文补发 */
    private record PendingSend(CompletableFuture<String> future, String raw,
                               java.util.function.Consumer<String> sender, long deadline) {}
    private final List<PendingSend> sends = new CopyOnWriteArrayList<>();

    public void configure(ModConfig config, TranslationManager manager) {
        this.config = config;
        this.manager = manager;
    }

    public boolean enabled() {
        return config != null && config.enabled && config.inputTranslateEnabled;
    }

    /** 新的一帧：跟随输入框内容变化，按需发起防抖翻译 */
    public void tick(Minecraft client) {
        tickSends();
        if (client == null || !enabled()) {
            reset();
            return;
        }
        Screen current = client.gui == null ? null : client.screen;
        EditBox focused = null;
        if (current != null) {
            var f = ((ContainerEventHandler) current).getFocused();
            if (f instanceof EditBox edit) {
                focused = edit;
            }
        }
        if (focused == null) {
            if (box != null) {
            }
            reset();
            return;
        }
        if (focused != box || current != screen) {
            reset();
            screen = current;
            box = focused;
            text = focused.getValue();
            preview = "";
            lastChangeAt = System.currentTimeMillis();
            return;
        }
        String value = focused.getValue();
        if (!value.equals(text)) {
            text = value;
            preview = "";
            pending = false;
            // 玩家手改了内容：不再是我们替换进去的译文，取消「已应用」状态
            if (appliedText != null && !appliedText.equals(value)) {
                appliedText = null;
            }
            hitBox = null;
            seq.incrementAndGet();
            lastChangeAt = System.currentTimeMillis();
        }
        if (!text.isEmpty() && !pending && preview.isEmpty()
                && System.currentTimeMillis() - lastChangeAt >= 250L) {
            request(text, seq.get(), false);
        }
    }

    private void reset() {
        screen = null;
        box = null;
        text = "";
        preview = "";
        pending = false;
        hitBox = null;
        appliedText = null;
        seq.incrementAndGet();
    }

    /** 发起一次翻译；immediate=true 时不等防抖（发送确认走这条） */
    private CompletableFuture<String> request(String raw, long mySeq, boolean immediate) {
        CompletableFuture<String> future = new CompletableFuture<>();
        if (config == null || manager == null) {
            future.complete(raw);
            return future;
        }
        ModConfig cfg = config;
        pending = true;
        worker.execute(() -> {
            String result = raw;
            try {
                String prepared = cfg.inputTranslateGlossary
                        ? Glossary.reverseReplace(raw) : raw;
                String source = cfg.inputTranslateSource == null ? "auto" : cfg.inputTranslateSource;
                String target = cfg.inputTranslateTarget == null ? "en" : cfg.inputTranslateTarget;
                result = manager.translateInput(prepared, source, target);
                if (result == null || result.isBlank()) {
                    result = raw;
                }
            } catch (Throwable t) {
                result = raw;
                LOGGER.warn("输入翻译请求失败，气泡将显示原文: {}", t.toString());
            }
            // 中文输入却原样返回，基本可以断定模型/服务出了问题；
            // 留一条日志便于区分「翻译失败」和「译文又被屏幕钩子翻回去」。
            if (result.equals(raw) && raw.chars().anyMatch(c -> c >= 0x4E00 && c <= 0x9FFF)) {
                LOGGER.warn("输入翻译回退原文（模型未给出译文）: {}", raw);
            }
            final String finalResult = result;
            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                client.execute(() -> {
                    if (mySeq == seq.get()) {
                        preview = finalResult;
                        pending = false;
                    }
                    future.complete(finalResult);
                });
            } else {
                future.complete(finalResult);
            }
        });
        return future;
    }

    /** 功能关闭 / 命令时不翻译，直接把原文交给发送方 */
    public void intercept(String raw, java.util.function.Consumer<String> apply) {
        if (!enabled() || raw == null || raw.isEmpty() || raw.startsWith("/")) {
            apply.accept(raw);
            return;
        }
        // 源/目标语言由输入翻译子页面单独配置，不限定"必须输入中文"：
        // 选 auto→中文时英文也要翻，选 中文→英文时中文才翻。
        awaitAndSend(raw, apply);
    }

    /**
     * 确认发送时调用：如果译文已经就绪就直接回传；否则等它（最多设置里的超时），
     * 超时回传原文。sender 一定会且只会被调用一次，且在渲染线程。
     */
    public void awaitAndSend(String raw, java.util.function.Consumer<String> sender) {
        if (!enabled()) {
            sender.accept(raw);
            return;
        }
        long mySeq = seq.incrementAndGet();
        CompletableFuture<String> f;
        if (preview != null && !preview.isEmpty() && text.equals(raw)) {
            f = CompletableFuture.completedFuture(preview);
        } else {
            f = request(raw, mySeq, true);
        }
        int wait = config == null ? 3000 : Math.max(500, config.inputTranslateWaitMs);
        PendingSend task = new PendingSend(f, raw, sender, System.currentTimeMillis() + wait);
        sends.add(task);
        f.whenComplete((result, err) -> {
            synchronized (sends) {
                if (!sends.remove(task)) {
                    return;   // 已被超时或 Esc 取消，别重复发
                }
            }
            sender.accept(result == null || result.isBlank() ? raw : result);
        });
    }

    /** 玩家在等译文时按 Esc：取消这次发送 */
    public void cancelSends() {
        synchronized (sends) {
            sends.clear();
        }
    }

    /** 当前输入框内容是否正是玩家点气泡替换进去的译文（是则确认时直接发、不再翻译） */
    public boolean isApplied(String value) {
        return appliedText != null && appliedText.equals(value);
    }

    /**
     * 玩家点击气泡：把输入框内容替换成气泡里的译文，并标记为「已应用」。
     * 同步更新 text，避免下一帧 tick 把这次程序替换当成玩家改字而清掉标记。
     */
    private void applyPreview(Minecraft client) {
        if (box == null || preview == null || preview.isEmpty() || appliedText != null) {
            return;
        }
        String translated = preview;
        client.execute(() -> {
            box.setValue(translated);
            box.setCursorPosition(translated.length());
            text = translated;
            appliedText = translated;
            preview = "";
            pending = false;
            hitBox = null;
            seq.incrementAndGet();
            lastChangeAt = System.currentTimeMillis();
        });
    }

    /** 屏幕鼠标点击：命中气泡则替换输入框内容为译文，返回 true 表示已消费该点击 */
    public boolean onClick(double mouseX, double mouseY) {
        if (!enabled() || config == null || hitBox == null || box == null || !box.isFocused()) {
            return false;
        }
        int[] b = hitBox;
        if (mouseX >= b[0] && mouseX <= b[0] + b[2] && mouseY >= b[1] && mouseY <= b[1] + b[3]) {
            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                applyPreview(client);
            }
            return true;
        }
        return false;
    }

    /** 每帧收尾超时的发送请求 */
    private void tickSends() {
        if (sends.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        synchronized (sends) {
            List<PendingSend> due = new ArrayList<>();
            for (PendingSend s : sends) {
                if (now >= s.deadline()) {
                    due.add(s);
                }
            }
            for (PendingSend s : due) {
                if (sends.remove(s)) {
                    s.sender().accept(s.raw());
                }
            }
        }
    }

    /** 光标旁的译文气泡：上方放不下就挪到下方，始终避开正在输入的文字 */
    public void render(Minecraft client, com.mojang.blaze3d.vertex.PoseStack pose, int mouseX, int mouseY) {
        Gfx g = new Gfx(pose, null);
        if (!enabled() || config == null || !config.inputTranslatePreview
                || box == null || !box.isFocused()) {
            return;
        }
        if (preview.isEmpty() && !pending) {
            return;
        }
        String shown = pending && preview.isEmpty() ? I18n.t("input.waiting") : preview;
        if (shown.isEmpty()) {
            return;
        }
        // 气泡里是"要发给服务器的译文"，从拆行到绘制全程都不能被屏幕文字翻译钩子接管。
        // 26.3 里 text(FormattedCharSequence) 和 Font.prepareText 都挂了翻译层，
        // 只在最后画字时标记 selfDraw 不够，拆行/宽度计算阶段也要一起包进来。
        TranslationHelper.beginSelfDraw();
        try {
            int fontH = client.font.lineHeight;
            int screenW = client.getWindow().getGuiScaledWidth();
            int screenH = client.getWindow().getGuiScaledHeight();
            // 气泡按可用宽度自动换行：左边只留一点，右边多留 12px 防贴边。
            // 关键是让"文字"对准光标，而不是让整个气泡对准光标，否则左右都加留白后文字会显得散。
            int padLeft = 4;
            int padRight = 12;
            int maxTextW = Math.max(60, Math.min(216, screenW - 56));
            List<FormattedCharSequence> wrapped = client.font.split(Component.literal(shown), maxTextW);
            int textW = 0;
            for (FormattedCharSequence line : wrapped) {
                textW = Math.max(textW, client.font.width(line));
            }
            int cursorX = box.getScreenX(box.getCursorPosition());
            // 多行输入框：按光标前的文字折行数算当前行，换行/滚动时气泡跟着走
            String before = text.substring(0, Math.min(box.getCursorPosition(), text.length()));
            int maxW = Math.max(40, box.getWidth() - 10);
            int lines = Math.max(1, client.font.split(Component.literal(before), maxW).size());
            int cursorY = box.y + 3 + (lines - 1) * fontH;

            int w = textW + padLeft + padRight;
            int h = wrapped.size() * fontH + 8;
            int gap = Math.max(2, config.inputTranslateGap);
            // 文字中心对准光标；气泡本身右边更宽，左边贴着文字
            int x = cursorX - textW / 2 - padLeft;
            x = Math.max(8, Math.min(x, screenW - w - 8));

            int boxTop = box.y;
            int boxBottom = box.y + box.getHeight();
            int y;
            if (config.inputTranslateAbove) {
                // 上方模式下气泡底边必须停在输入框上沿之外，绝不压到光标所在行
                y = Math.min(cursorY - gap - h, boxTop - 2 - h);
                if (y < 8) {
                    y = Math.max(cursorY + fontH + gap, boxBottom + 2);
                }
            } else {
                // 下方模式同理：气泡顶边必须在输入框下沿之外
                y = Math.max(cursorY + fontH + gap, boxBottom + 2);
                if (y + h > screenH - 8) {
                    y = Math.min(cursorY - gap - h, boxTop - 2 - h);
                }
            }
            y = Math.max(8, Math.min(y, screenH - h - 8));

            g.fill(x, y, x + w, y + h, 0xDD14161C);
            for (int i = 0; i < wrapped.size(); i++) {
                g.text(client.font, wrapped.get(i), x + padLeft, y + 4 + i * fontH, 0xFFFFFFFF);
            }
            // 译文就绪（不是"翻译中"占位）才记录命中矩形，供点击替换为译文
            if (appliedText == null && !pending && !preview.isEmpty()) {
                hitBox = new int[]{x, y, w, h};
            } else {
                hitBox = null;
            }
        } finally {
            TranslationHelper.endSelfDraw();
        }
    }
}
