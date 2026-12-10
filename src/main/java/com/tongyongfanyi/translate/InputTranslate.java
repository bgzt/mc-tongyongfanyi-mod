package com.tongyongfanyi.translate;

import com.tongyongfanyi.config.I18n;
import com.tongyongfanyi.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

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
        Screen current = client.gui == null ? null : client.gui.screen();
        EditBox focused = null;
        if (current instanceof ContainerEventHandler handler
                && handler.getFocused() instanceof EditBox edit) {
            focused = edit;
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
            } catch (Throwable ignored) {
                result = raw;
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
    public void render(Minecraft client, GuiGraphicsExtractor g, int mouseX, int mouseY) {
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
        int cursorY = box.getY() + 3 + (lines - 1) * fontH;

        int w = textW + padLeft + padRight;
        int h = wrapped.size() * fontH + 8;
        int gap = Math.max(2, config.inputTranslateGap);
        // 文字中心对准光标；气泡本身右边更宽，左边贴着文字
        int x = cursorX - textW / 2 - padLeft;
        x = Math.max(8, Math.min(x, screenW - w - 8));
        int y;
        if (config.inputTranslateAbove) {
            y = cursorY - gap - h;
            if (y < 8) {
                y = cursorY + fontH + gap;
            }
        } else {
            y = cursorY + fontH + gap;
            if (y + h > screenH - 8) {
                y = cursorY - gap - h;
            }
        }
        y = Math.max(8, Math.min(y, screenH - h - 8));
        g.fill(x, y, x + w, y + h, 0xDD14161C);
        // 气泡里是"要发给服务器的译文"，不能再被屏幕文字翻译钩子翻回中文。
        // GuiGraphicsExtractor.text(FormattedCharSequence) 在 26.3 会被通用翻译层接管，
        // 必须用 selfDraw 标记明确跳过（HUD 状态行也是这么做的）。
        TranslationHelper.beginSelfDraw();
        try {
            for (int i = 0; i < wrapped.size(); i++) {
                g.text(client.font, wrapped.get(i), x + padLeft, y + 4 + i * fontH, 0xFFFFFFFF);
            }
        } finally {
            TranslationHelper.endSelfDraw();
        }
    }
}
