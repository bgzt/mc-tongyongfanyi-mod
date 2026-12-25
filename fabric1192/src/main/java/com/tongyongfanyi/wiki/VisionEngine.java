package com.tongyongfanyi.wiki;

import com.tongyongfanyi.translate.Glossary;
import com.tongyongfanyi.translate.TranslationManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 识图引擎：读出"当前任务/NPC 名"并反查成英文，供 Wiki 搜索。
 *
 * <p>两条路径：
 * <ol>
 *   <li><b>视觉模型</b>（当前模型支持 vision）：截游戏屏 → base64 → 视觉模型读文字；</li>
 *   <li><b>OCR 兜底</b>（无视觉模型）：直接读游戏内存里的文字（积分板 SIDEBAR、BOSS 栏、
 *       附近实体名）——比截图 OCR 更准、零额外内存。</li>
 * </ol>
 *
 * <p>无论哪条路径，读到的中文 NPC/任务名都会经 {@link #toEnglish} 反查回模组翻译前的原始英文
 * （翻译缓存 + 词表），这样去 Wiki 搜的是真名，不是机翻回去的错误名字。
 */
public final class VisionEngine {
    private static final Logger LOGGER = LoggerFactory.getLogger("tongyongfanyi-wiki");

    /** 最近一次扫到的「NPC 名 → 世界坐标」，供问答回答里附坐标（仅本地，不发包） */
    private static final Map<String, double[]> NPC_COORDS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 刷新附近带名字实体（NPC）的坐标表。客户端 tick 调用，纯读取内存里的实体位置，
     * 不发任何网络包。只记录视野正前方、16 格内的实体。
     */
    public static void refreshNpcCoords() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            return;
        }
        try {
            net.minecraft.world.phys.Vec3 look = mc.player.getLookAngle();
            double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
            net.minecraft.world.phys.AABB box = mc.player.getBoundingBox().inflate(16);
            for (Entity e : mc.level.getEntities(mc.player, box, ent -> true)) {
                if (e.getCustomName() == null) {
                    continue;
                }
                String n = plain(e.getCustomName());
                if (n.isBlank()) {
                    continue;
                }
                net.minecraft.world.phys.Vec3 to = new net.minecraft.world.phys.Vec3(
                        e.getX() - px, e.getY() - py, e.getZ() - pz);
                double len = to.length();
                if (len > 16 || len < 0.5 || look.dot(to.normalize()) <= 0.9) {
                    continue;   // 只要视野正前方 ±26° 内、16 格内的
                }
                NPC_COORDS.put(n, new double[]{e.getX(), e.getY(), e.getZ()});
            }
        } catch (Throwable ignored) {
        }
    }

    /** 查最近扫到的某个 NPC 名（可含中/英）的世界坐标；没有返回 null */
    public static double[] npcCoord(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        double[] hit = NPC_COORDS.get(name);
        if (hit != null) {
            return hit;
        }
        String low = name.toLowerCase(java.util.Locale.ROOT);
        for (Map.Entry<String, double[]> e : NPC_COORDS.entrySet()) {
            String k = e.getKey().toLowerCase(java.util.Locale.ROOT);
            if (k.contains(low) || low.contains(k)) {
                return e.getValue();
            }
        }
        return null;
    }

    private final TranslationManager manager;

    public VisionEngine(TranslationManager manager) {
        this.manager = manager;
    }

    /** 识图结果 */
    public record Result(boolean visionUsed, String recognized, List<String> searchTerms) {
    }

    /**
     * 执行一次识图。<b>异步</b>：截图要排渲染线程，模型调用在后台线程；完成后回调。
     * 方式取设置里的识图模式（见 {@link #recognize(Consumer, Consumer, String)}）。
     */
    public void recognize(Consumer<String> progress, Consumer<Result> done) {
        recognize(progress, done, manager.visionMode());
    }

    /**
     * 执行一次识图。<b>两路融合</b>：
     * <ol>
     *   <li><b>真 OCR</b>（游戏内存里的 Component 原文）——任务/BOSS/NPC 名零误差；</li>
     *   <li><b>视觉模型</b>（截图识别）——补内存里没有的文字（图标字、告示牌、贴画）。</li>
     * </ol>
     * 两路结果合并去重后一起提取 Wiki 搜索词，互相印证、取长补短。
     * 选中纯文本模型时只有第一路（除非玩家没开 OCR，那视觉也不可用）。
     *
     * @param mode 兼容旧设置：ocr=只读内存文字；vision=只走视觉；auto=两路都试
     */
    public void recognize(Consumer<String> progress, Consumer<Result> done, String mode) {
        boolean ocrOnly = "ocr".equalsIgnoreCase(mode);

        // 用户明确要求的流程：先看截图（画面里真实有什么），再结合 OCR 读到的游戏内文字
        // （积分板、BOSS 栏等）。所以 auto/vision 模式【无条件截图】，不再看 supportsVision
        // 的实时探测结果——那个 /api/show 探测一旦超时或模型刚预热没就绪就返回 false，
        // 导致整张图都不截、退化成纯 OCR，才会把身后的宠物当成"面前的 NPC"。
        final String inGame = manager.ocrEnabled() ? readInGameText(true) : "";

        if (ocrOnly) {
            // 显式「只读游戏内文字」模式：纯文本模型用，不截图
            say(progress, "OCR：正在读取游戏内文字…");
            finish(inGame, false, done);
            return;
        }

        // auto / vision：先截图，把画面交给视觉模型；OCR 文字作为辅助叠加。
        // 视觉成功时 OCR 排后面（画面为准）；视觉失败才退回纯 OCR 结果。
        say(progress, "正在截图识别画面 + 读取游戏内文字…");
        ScreenCapture.capture().thenAccept(base64 -> {
            String visionText = "";
            boolean usedVision = false;
            if (base64 != null) {
                try {
                    visionText = manager.chatWithImage(
                            VisionPrompts.recognizeSystem(), VisionPrompts.recognizeUser(), base64);
                    usedVision = !visionText.isBlank();
                } catch (Exception e) {
                    LOGGER.info("视觉识图失败，仅用游戏内文字：{}", e.toString());
                }
            } else {
                LOGGER.info("截图为空（可能未在世界里或渲染时机未到），仅用游戏内文字");
            }
            // 视觉在前（画面为准），OCR 在后；视觉成功时给 OCR 加标注，便于模型区分
            String merged;
            if (usedVision && !inGame.isBlank()) {
                merged = visionText + "\n【游戏内文字（辅助参考，可能含画面里看不到的实体，以画面为准）】\n" + inGame;
            } else {
                merged = merge(inGame, visionText);
            }
            finish(merged, usedVision, done);
        });
    }

    /**
     * 用调用方给的图片（base64 PNG）识别——框选截图专用：不走自动截图，直接用框出的那块画面。
     * 游戏内文字（OCR）仍作辅助叠加，识别结果走同一套搜索词提取与问答流程。
     *
     * <p><b>阻塞方法</b>，需在后台线程调用。
     */
    public Result recognizeImage(String base64, Consumer<String> progress) {
        if (base64 == null || base64.isBlank()) {
            return new Result(false, "", List.of());
        }
        // 框选模式只读「屏幕上的文字」（积分板/BOSS栏等），绝不再叠加周围实体扫描。
        // 附近 NPC 是全景扫描的结果，跟玩家框的那一小块毫无关系——之前视觉模型 400
        // 退回纯 OCR 时把它混进搜索词，才出现「截了积分板任务名却答成离我最近的 NPC」。
        final String inGame = manager.ocrEnabled() ? readInGameText(false) : "";
        say(progress, "正在识别框选的画面…");
        String visionText = "";
        boolean usedVision = false;
        try {
            visionText = manager.chatWithImage(
                    VisionPrompts.recognizeSystem(), VisionPrompts.recognizeUser(), base64);
            usedVision = !visionText.isBlank();
        } catch (Exception e) {
            LOGGER.info("框选画面识别失败：{}", e.toString());
        }
        if (!usedVision) {
            LOGGER.info("框选画面视觉识别无有效输出，仅用游戏内文字（OCR）");
        }
        String merged = (usedVision && !inGame.isBlank())
                ? visionText + "\n【游戏内文字（辅助参考，以画面为准）】\n" + inGame
                : merge(inGame, visionText);
        // finish 会提取搜索词并打日志；这里直接构造 Result，逻辑等价
        List<String> terms = extractSearchTerms(merged);
        LOGGER.info("框选识图完成（{}）：{}\n提取搜索词：{}", usedVision ? "视觉" : "文字", merged, terms);
        return new Result(usedVision, merged == null ? "" : merged, terms);
    }

    /** 合并两路文字，按行去重（保留顺序：内存文字在前，因为它更准） */
    private static String merge(String inGame, String visionText) {
        StringBuilder out = new StringBuilder();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        for (String src : new String[]{inGame == null ? "" : inGame, visionText == null ? "" : visionText}) {
            for (String line : src.split("\\R")) {
                String s = line.trim();
                if (!s.isEmpty() && seen.add(s)) {
                    out.append(s).append('\n');
                }
            }
        }
        return out.toString();
    }

    private void finish(String recognized, boolean visionUsed, Consumer<Result> done) {
        List<String> terms = extractSearchTerms(recognized);
        LOGGER.info("识图完成（{}）：{}\n提取搜索词：{}", visionUsed ? "视觉" : "游戏内文字",
                recognized == null ? "(空)" : recognized, terms);
        done.accept(new Result(visionUsed, recognized == null ? "" : recognized, terms));
    }

    /** 从识别文本里提取可用于 Wiki 搜索的词：反查中文→英文 */
    private List<String> extractSearchTerms(String recognized) {
        Set<String> out = new LinkedHashSet<>();
        if (recognized == null || recognized.isBlank()) {
            return List.copyOf(out);
        }
        // 按行读"1. 当前任务：xxx" 这种格式，取冒号后的内容
        for (String line : recognized.split("\\R")) {
            String s = line.trim();
            int colon = indexOfAny(s, ':', '：');
            if (colon >= 0 && s.length() > colon + 1) {
                s = s.substring(colon + 1).trim();
            } else {
                s = s.replaceFirst("^\\d+[.、]\\s*", "").trim();
            }
            // 去掉 NPC 行里的"（坐标 x,y,z，距离 N 格）"后缀，避免污染搜索词
            int bracket = indexOfAny(s, '（', '(');
            if (bracket > 0) {
                s = s.substring(0, bracket).trim();
            }
            if (s.isEmpty() || s.equals("看不清") || s.contains("没有") || s.length() > 80) {
                continue;
            }
            // 过滤翻译状态栏等 UI 噪声：如 "auto>zh-CN|SKYBLOCK"、"xx→zh_CN"、"§a就绪" 这类。
            // 这些是模组自己/其它 mod 的 HUD 文字被误读进来，不是游戏里的物品/NPC 名。
            if (isUiNoise(s)) {
                continue;
            }
            String en = toEnglish(s);
            if (en != null && !en.isBlank() && !isUiNoise(en)) {
                out.add(en);
                if (out.size() >= 3) {
                    break;
                }
            }
        }
        return List.copyOf(out);
    }

    /**
     * 判断一段识别文字是不是 UI 状态噪声（不是游戏里的实体/物品名）。
     *
     * <p>典型来源：翻译模组的语言状态栏（"auto>zh-CN"、"zh→en"）、带颜色代码的状态文字
     * （"§a就绪"）、以及被 "|" 拼起来的状态串（"auto>zh-CN|SKYBLOCK"）。这些会被 OCR
     * 或翻译缓存反查混进识别结果，喂给 Wiki 只会得到一堆无关搜索词。
     */
    private static boolean isUiNoise(String s) {
        if (s == null || s.isBlank()) {
            return true;
        }
        // Minecraft 颜色/格式代码
        if (s.indexOf('§') >= 0) {
            return true;
        }
        // 翻译语言状态："auto>zh-CN"、"zh→en"、"en → zh_cn" 等
        // 语言代码形如 en / zh-CN / zh_cn / auto，中间是 > → -> 之类
        if (s.matches("(?i)^[a-z]{2,4}(?:[_-][a-z]{2,4})?\\s*(?:>|→|->)\\s*[a-z]{2,4}(?:[_-][a-z]{2,4})?.*$")) {
            return true;
        }
        // 以 "auto>" / "auto→" 开头（源语言自动检测的状态栏）
        if (s.matches("(?i)^auto\\s*(?:>|→|->).*$")) {
            return true;
        }
        return false;
    }

    /** 中文名 → 原始英文：先查翻译缓存，再查词表；英文原样返回 */
    private String toEnglish(String name) {
        String n = name.trim();
        // 已经是英文专名：直接返回
        if (java.util.regex.Pattern.compile("^[A-Za-z][A-Za-z0-9' _\\-]*$").matcher(n).matches()) {
            return n;
        }
        // 1) 翻译缓存反查（最准：模组自己翻译前的原文）
        String original = manager.findOriginal(n);
        if (original != null && !original.isBlank() && !isUiNoise(original)) {
            LOGGER.info("识图反查（缓存）：{} → {}", n, original);
            return original;
        }
        // 缓存被 UI 状态文字污染时（如 "空岛 → auto>zh-CN|SKYBLOCK"），忽略它继续走词表
        // 2) 词表反查（整句 + 精确）
        String reversed = Glossary.reverseReplace(n);
        if (reversed != null && !reversed.equals(n) && !reversed.isBlank()) {
            LOGGER.info("识图反查（词表）：{} → {}", n, reversed);
            return reversed;
        }
        String exact = Glossary.reverseExact(n);
        if (exact != null) {
            return exact;
        }
        // 反查不到：返回中文，让 WikiFetcher 至少能试（虽然多半搜不到）
        return n;
    }

    /**
     * OCR 兜底：直接读游戏内存里的文字（纯只读，不发包、不改游戏状态）。
     *
     * <p>读四类信息：
     * <ol>
     *   <li>积分板 SIDEBAR 的目标行 + BOSS 栏；</li>
     *   <li>附近带名字的实体（NPC）——按距离排序、带坐标，标出"正前方"那个，
     *       让百科能凭名字 + 位置反推出是哪个 NPC；</li>
     *   <li>地上掉落物（ItemEntity）与展示框（ItemFrame）里的物品名；</li>
     *   <li>文本展示实体（TextDisplay）的文字。</li>
     * </ol>
     * 扫描半径来自 {@code config.ocrRadius}（16/24/32/48，默认 24）。
     */
    /**
     * @param includeEntities true=全屏识图，连附近实体一起读；false=框选识图，只读积分板/BOSS栏等屏幕文字
     */
    private String readInGameText(boolean includeEntities) {
        StringBuilder sb = new StringBuilder();
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.level == null) {
                return "";
            }
            Level level = mc.level;
            // 积分板 SIDEBAR
            Scoreboard board = level.getScoreboard();
            Objective obj = board.getDisplayObjective(net.minecraft.world.scores.Scoreboard.DISPLAY_SLOT_SIDEBAR);
            if (obj != null) {
                sb.append("当前任务/目标：").append(plain(obj.getDisplayName())).append('\n');
                for (net.minecraft.world.scores.Score e : board.getPlayerScores(obj)) {
                    String owner = e.getOwner();
                    var team = board.getPlayersTeam(owner);
                    Component line = Component.literal(owner);
                    if (team != null) {
                        line = team.getPlayerPrefix().copy().append(owner).append(team.getPlayerSuffix());
                    }
                    String txt = plain(line);
                    if (!txt.isBlank()) {
                        sb.append(txt).append('\n');
                    }
                }
            }
            // BOSS 栏
            try {
                Field of = Minecraft.class.getDeclaredField("bossOverlay");
                of.setAccessible(true);
                Object overlay = of.get(mc);
                if (overlay != null) {
                    Field ef = BossHealthOverlay.class.getDeclaredField("events");
                    ef.setAccessible(true);
                    Map<?, ?> events = (Map<?, ?>) ef.get(overlay);
                    for (Object v : events.values()) {
                        Component name = (Component) v.getClass().getMethod("getName").invoke(v);
                        sb.append("BOSS 栏：").append(plain(name)).append('\n');
                    }
                }
            } catch (Exception ignored) {
            }

            // 框选识图：只保留积分板/BOSS栏这类「屏幕文字」，到此为止。
            // 下面按半径扫周围实体（NPC/掉落物/展示框）属于全屏识图才需要的信息，
            // 与玩家框选的那一小块画面无关，绝不能混进框选结果里。
            if (!includeEntities) {
                return sb.toString();
            }

            if (mc.player == null) {
                return sb.toString();
            }
            int radius = 24;
            try {
                if (manager != null && manager.config() != null && manager.config().ocrRadius > 0) {
                    radius = manager.config().ocrRadius;
                }
            } catch (Exception ignored) {
            }

            net.minecraft.world.phys.AABB box = mc.player.getBoundingBox().inflate(radius);
            net.minecraft.world.phys.Vec3 look = mc.player.getLookAngle();
            double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();

            // 1) 带名字的实体（NPC）：按距离排序，记录坐标 + 是否在正前方
            List<Entity> named = new ArrayList<>();
            Set<String> drops = new LinkedHashSet<>();   // 掉落物 / 展示框物品
            Set<String> displays = new LinkedHashSet<>(); // 文本展示实体文字
            for (Entity e : level.getEntities(mc.player, box, ent -> true)) {
                if (e == mc.player) {
                    continue;
                }
                // 掉落物
                if (e instanceof net.minecraft.world.entity.item.ItemEntity ie) {
                    String itemName = plain(ie.getItem().getHoverName());
                    if (!itemName.isBlank()) {
                        drops.add(itemName + "×" + ie.getItem().getCount());
                    }
                    continue;
                }
                // 展示框（含发光展示框）
                if (e instanceof net.minecraft.world.entity.decoration.ItemFrame fr) {
                    net.minecraft.world.item.ItemStack st = fr.getItem();
                    if (st != null && !st.isEmpty()) {
                        String itemName = plain(st.getHoverName());
                        if (!itemName.isBlank()) {
                            drops.add("展示框：" + itemName);
                        }
                    }
                    continue;
                }
                // 文本展示实体：getText 是 private，反射读
                if ("net.minecraft.world.entity.Display$TextDisplay".equals(e.getClass().getName())) {
                    try {
                        java.lang.reflect.Method mt = e.getClass().getDeclaredMethod("getText");
                        mt.setAccessible(true);
                        String txt = plain((Component) mt.invoke(e));
                        if (!txt.isBlank()) {
                            displays.add(txt);
                        }
                    } catch (Exception ignored) {
                    }
                    continue;
                }
                // 普通带名字实体（NPC）
                if (e.getCustomName() != null) {
                    named.add(e);
                }
            }

            // 只列【画面正前方】的实体：视野夹角内 + 近距离。身后/侧面的宠物不在画面里，
            // 绝不能列进去（否则"这个 NPC 是谁"会答成身后的宠物）。
            List<Entity> inView = new ArrayList<>();
            for (Entity e : named) {
                String n = plain(e.getCustomName());
                if (n.isBlank()) {
                    continue;
                }
                double dist = Math.sqrt(e.distanceToSqr(px, py, pz));
                if (dist > 24 || dist < 0.5) {
                    continue;
                }
                net.minecraft.world.phys.Vec3 to = new net.minecraft.world.phys.Vec3(
                        e.getX() - px, e.getY() - py, e.getZ() - pz);
                double len = to.length();
                // 点积 > 0.94 约等于视线正前方 ±20°，只保留画面中央附近的实体
                if (len > 0.01 && look.dot(to.normalize()) > 0.94) {
                    inView.add(e);
                }
            }
            if (!inView.isEmpty()) {
                inView.sort(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(px, py, pz)));
                int max = Math.min(4, inView.size());
                for (int i = 0; i < max; i++) {
                    Entity e = inView.get(i);
                    String n = plain(e.getCustomName());
                    double dist = Math.sqrt(e.distanceToSqr(px, py, pz));
                    sb.append("画面正前方 NPC：").append(n)
                      .append("（距离 ").append((int) dist).append(" 格）\n");
                }
            }
            if (!drops.isEmpty()) {
                sb.append("周围物品：").append(String.join("、", drops)).append('\n');
            }
            if (!displays.isEmpty()) {
                sb.append("现场文字：").append(String.join(" / ", displays)).append('\n');
            }
        } catch (Exception e) {
            LOGGER.info("读取游戏内文字失败：{}", e.toString());
        }
        return sb.toString();
    }

    private static String plain(Component c) {
        return c == null ? "" : c.getString();
    }

    private static int indexOfAny(String s, char a, char b) {
        int i = s.indexOf(a);
        int j = s.indexOf(b);
        if (i < 0) {
            return j;
        }
        if (j < 0) {
            return i;
        }
        return Math.min(i, j);
    }

    private static void say(Consumer<String> listener, String msg) {
        if (listener != null) {
            try {
                listener.accept(msg);
            } catch (Throwable ignored) {
            }
        }
    }
}
