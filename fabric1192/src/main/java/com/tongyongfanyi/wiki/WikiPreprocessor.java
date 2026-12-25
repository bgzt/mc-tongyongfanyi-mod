package com.tongyongfanyi.wiki;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wiki 正文预处理器：把 MediaWiki 返回的原始纯文本整理成 2B 小模型容易读的格式。
 *
 * <p>设计稿见项目根目录 {@code WIKI_READING_GUIDE.md} 第三节（R1~R9）。
 * <b>本类只做移动/删除/贴标签，绝不改写 Wiki 的句子或数值</b>——
 * 数字、坐标、版本号一律原样保留，避免模型读到被改过的内容后算出错误答案。
 *
 * <p>处理链路（对应 R1~R9）：
 * <ol>
 *   <li>去掉私有区图标字符 U+E000~U+E0FF；</li>
 *   <li>合并连续空行；</li>
 *   <li>砍掉没有任何内容的空小节（Grandma 页这种能砍掉大半）；</li>
 *   <li>同层同名标题去重（Hyperion 页有两个 Crafting）；</li>
 *   <li>英文小节标题换成中文标签【用途】【机制】…给模型一个分类信号；</li>
 *   <li>按问题类型只保留相关小节（问"干嘛的"就别喂 Trivia）；</li>
 *   <li>冷知识/历史/导航/参考/游戏消息默认丢弃；</li>
 *   <li>限长：单篇默认 1200 字符，导语永远保留；</li>
 *   <li>数字保护在提示词层做（见 {@link WikiPrompts}）。</li>
 * </ol>
 */
public final class WikiPreprocessor {

    /** 单篇正文默认上限；导语永远保留，超出时按小节优先级裁剪 */
    public static final int DEFAULT_PER_PAGE = 8000;
    /** 多篇合并后的总上限：BundledRuntime.NUM_CTX=1536，不能喂太多 */
    public static final int DEFAULT_TOTAL = 14000;

    /** 小节标题：== Title == / === Title === … */
    private static final Pattern HEADING = Pattern.compile("^(={2,6})\\s*(.*?)\\s*\\1\\s*$");
    /** 私有区图标字符 */
    private static final Pattern ICONS = Pattern.compile("[\\uE000-\\uE0FF]+");

    /** 问题类型 */
    public enum Kind {
        WHAT,       // 是什么 / 干嘛的 / 用途
        OBTAIN,     // 怎么获得 / 哪里掉
        WHERE,      // 在哪 / 位置
        HOWTO,      // 任务怎么做 / 步骤
        STATS,      // 属性 / 数值
        HISTORY,    // 历史 / 版本
        GENERAL     // 兜底：保留所有非空节
    }

    /** 一小节 */
    private static final class Section {
        final int level;
        final String rawTitle;
        /** 祖先标题（从顶层到父级），用于判断嵌套小节的语义归属 */
        final List<String> ancestors = new ArrayList<>();
        String label;
        /** 这个 label 是否由父节继承而来（子节标题本身无明确语义时） */
        String effectiveLabel;
        final List<String> lines = new ArrayList<>();

        Section(int level, String rawTitle) {
            this.level = level;
            this.rawTitle = rawTitle;
        }

        boolean hasBody() {
            for (String line : lines) {
                if (!line.isBlank()) {
                    return true;
                }
            }
            return false;
        }
    }

    private WikiPreprocessor() {
    }

    /**
     * 整理一篇 Wiki 正文。
     *
     * @param page    原始页面
     * @param question 玩家问题（用于挑相关小节）
     * @param maxChars 单篇上限
     * @return 整理后的文本；正文为空时返回 null
     */
    public static String prepare(WikiFetcher.Page page, String question, int maxChars) {
        if (page == null || page.extract() == null) {
            return null;
        }
        String body = ICONS.matcher(page.extract()).replaceAll("");   // R1
        body = collapseBlankLines(body);                              // R2

        List<Section> sections = parse(body);
        if (sections.isEmpty()) {
            return null;
        }
        filterEmptyAndDuplicate(sections);                            // R3 + R4
        for (Section s : sections) {
            s.label = labelOf(s.rawTitle);                            // R5
            s.effectiveLabel = effectiveLabel(s);                     // R5 补充：嵌套小节的语义归属
        }

        StringBuilder out = new StringBuilder();
        out.append("【条目】").append(page.title()).append('\n');

        // 导语永远保留：一句话定义是回答质量的最大保障
        Section intro = sections.get(0);
        appendLines(out, intro.lines, maxChars);

        // 不再按问题类型只挑几个小节：实测有用的属性/用法/列表常常排在页面尾部，
        // 按 kind 过滤会把它们整段丢掉。只有导航/参考资料这类纯噪音才跳过，
        // 其余按原文顺序全部保留，放不下时才在 maxChars 处截断。
        for (int i = 1; i < sections.size(); i++) {
            Section s = sections.get(i);
            String eff = s.effectiveLabel;
            if (isNoise(eff)) {
                continue;
            }
            if (out.length() >= maxChars) {
                out.append("\n（资料已截断）");
                break;
            }
            out.append('\n').append(eff).append('\n');
            appendLines(out, s.lines, maxChars - out.length());
        }
        return out.toString();
    }

    /** 把多篇整理结果拼成一份资料，带【资料N：标题】来源标签 */
    public static String combine(List<String> prepared, int maxTotal) {
        if (prepared == null || prepared.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        int n = 0;
        for (String p : prepared) {
            if (p == null || p.isBlank()) {
                continue;
            }
            n++;
            String title = extractTitle(p);
            int left = maxTotal - out.length();
            if (left <= 40) {
                break;
            }
            String piece = p.length() > left ? p.substring(0, left) + "\n（资料已截断）" : p;
            out.append("\n【资料").append(n).append("：").append(title).append("】\n")
                    .append(piece).append('\n');
        }
        return out.toString().trim();
    }

    /** 判断问题类型：中文优先，英文关键词兜底 */
    public static Kind classify(String question) {
        if (question == null || question.isBlank()) {
            return Kind.GENERAL;
        }
        String q = question.toLowerCase(Locale.ROOT);
        if (has(q, "历史", "版本", "以前", "history", "old version")) {
            return Kind.HISTORY;
        }
        if (has(q, "怎么获得", "获得", "获取", "哪里掉", "掉落", "怎么得到", "how to get", "obtain", "drop")) {
            return Kind.OBTAIN;
        }
        if (has(q, "在哪", "哪里", "位置", "坐标", "where", "location")) {
            return Kind.WHERE;
        }
        if (has(q, "怎么做", "任务", "步骤", "如何完成", "how to", "quest")) {
            return Kind.HOWTO;
        }
        if (has(q, "属性", "数值", "多少", "几级", "stats", "damage", "speed")) {
            return Kind.STATS;
        }
        if (has(q, "是什么", "干嘛", "什么用", "作用", "用途", "介绍", "what is", "what does")) {
            return Kind.WHAT;
        }
        return Kind.GENERAL;
    }

    // ------------------------------------------------------------------ 内部

    private static boolean has(String q, String... keys) {
        for (String k : keys) {
            if (q.contains(k)) {
                return true;
            }
        }
        return false;
    }

    /** 按标题行切分成小节；第 0 个是导语（level=0，无标题） */
    private static List<Section> parse(String body) {
        List<Section> out = new ArrayList<>();
        Section intro = new Section(0, "");
        out.add(intro);
        Section current = intro;
        // 记录每一层最近的 Section，用于给嵌套小节填祖先
        Map<Integer, Section> stack = new LinkedHashMap<>();
        for (String line : body.split("\\R", -1)) {
            Matcher m = HEADING.matcher(line);
            if (m.matches()) {
                int level = m.group(1).length();
                current = new Section(level, m.group(2).trim());
                // 祖先 = 所有比自己浅的层级里最近的那个标题
                for (Map.Entry<Integer, Section> e : stack.entrySet()) {
                    if (e.getKey() < level) {
                        current.ancestors.add(e.getValue().rawTitle);
                    }
                }
                stack.entrySet().removeIf(e -> e.getKey() >= level);
                stack.put(level, current);
                out.add(current);
            } else {
                current.lines.add(line);
            }
        }
        return out;
    }

    /**
     * 计算一个小节实际该归到哪个语义分类。
     *
     * <p>关键：Wiki 里 {@code == Usage ==} 下面常挂 {@code === Crafting ===}
     * 这种子节（讲的是"这把剑能合成成别的变体"，属于用途）。如果只按子节标题
     * 分类，会被误判成【合成】而在问"干嘛的"时被过滤掉。所以：
     * <ol>
     *   <li>先看自身标题能不能映射到明确语义；</li>
     *   <li>Crafting 这种歧义标题，若父节是 Usage/Mechanics，就跟随父节；</li>
     *   <li>自身是泛标题（Tips 等）但也参考祖先补充。</li>
     * </ol>
     */
    private static String effectiveLabel(Section s) {
        String own = s.label;
        String parent = s.ancestors.isEmpty() ? "" : labelOf(s.ancestors.get(s.ancestors.size() - 1));
        // Crafting 在 Usage / Mechanics 之下时算父节的语义
        if ("【合成】".equals(own)) {
            if ("【用途】".equals(parent) || "【机制】".equals(parent)) {
                return parent;
            }
        }
        // 自身未被识别（形如【Fishing】）时，若顶层是明确分类，跟随顶层
        if (own.startsWith("【") && own.endsWith("】") && !isKnownLabel(own)
                && !s.ancestors.isEmpty()) {
            String top = labelOf(s.ancestors.get(0));
            if (isKnownLabel(top)) {
                return top;
            }
        }
        return own;
    }

    /** 是否是已知的标准语义标签 */
    private static boolean isKnownLabel(String label) {
        return label.equals("【获得方式】") || label.equals("【合成】") || label.equals("【用途】")
                || label.equals("【机制】") || label.equals("【位置】") || label.equals("【掉落】")
                || label.equals("【提示】") || label.equals("【属性数值】") || label.equals("【需求条件】")
                || label.equals("【游戏消息】") || label.equals("【列表】") || label.equals("【其他来源】")
                || label.equals("【冷知识】") || label.equals("【历史】") || label.equals("【导航】")
                || label.equals("【参考资料】") || label.equals("【对话】");
    }

    /** R3：砍空节；R4：同层同名标题只留第一个 */
    private static void filterEmptyAndDuplicate(List<Section> sections) {
        Map<String, Set<Integer>> seen = new HashMap<>();
        for (int i = sections.size() - 1; i >= 1; i--) {
            Section s = sections.get(i);
            if (!s.hasBody()) {
                sections.remove(i);
                continue;
            }
            String key = s.rawTitle.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
            Set<Integer> levels = seen.computeIfAbsent(key, k -> new HashSet<>());
            if (!levels.add(s.level)) {
                sections.remove(i);
            }
        }
    }

    /** R5：英文标题 → 中文标签；未命中保留英文原名 */
    private static String labelOf(String raw) {
        String t = raw.toLowerCase(Locale.ROOT).trim();
        if (t.startsWith("obtaining") || t.startsWith("acquisition")) {
            return "【获得方式】";
        }
        if (t.startsWith("crafting")) {
            return "【合成】";
        }
        if (t.startsWith("usage")) {
            return "【用途】";
        }
        if (t.startsWith("mechanics") || t.startsWith("mechanic")) {
            return "【机制】";
        }
        if (t.startsWith("location") || t.startsWith("where")) {
            return "【位置】";
        }
        if (t.startsWith("drop")) {
            return "【掉落】";
        }
        if (t.startsWith("tips")) {
            return "【提示】";
        }
        if (t.startsWith("statistic") || t.startsWith("attributes")) {
            return "【属性数值】";
        }
        if (t.startsWith("requirement") || t.startsWith("prerequisite")) {
            return "【需求条件】";
        }
        if (t.startsWith("game messages")) {
            return "【游戏消息】";
        }
        if (t.startsWith("list of")) {
            return "【列表】";
        }
        if (t.startsWith("miscellaneous")) {
            return "【其他来源】";
        }
        if (t.startsWith("trivia")) {
            return "【冷知识】";
        }
        if (t.startsWith("history")) {
            return "【历史】";
        }
        if (t.startsWith("navigation")) {
            return "【导航】";
        }
        if (t.startsWith("reference")) {
            return "【参考资料】";
        }
        if (t.startsWith("dialogue")) {
            return "【对话】";
        }
        return "【" + raw.trim() + "】";
    }

    /** R7：纯导航/参考类噪音节；冷知识、历史这类也保留（有价值信息常在尾部） */
    private static boolean isNoise(String label) {
        return label.equals("【导航】") || label.equals("【参考资料】")
                || label.equals("【游戏消息】");
    }

    /** R6：什么问题看哪些节 */
    private static Set<String> wantedLabels(Kind kind) {
        Set<String> s = new HashSet<>();
        switch (kind) {
            case WHAT -> {
                s.add("【用途】");
                s.add("【机制】");
            }
            case OBTAIN -> {
                s.add("【获得方式】");
                s.add("【合成】");
                s.add("【掉落】");
                s.add("【需求条件】");
                s.add("【机制】");
            }
            case WHERE -> {
                s.add("【位置】");
                s.add("【提示】");
                s.add("【列表】");
                s.add("【其他来源】");
            }
            case HOWTO -> {
                s.add("【机制】");
                s.add("【用途】");
                s.add("【提示】");
                s.add("【列表】");
            }
            case STATS -> {
                s.add("【属性数值】");
                s.add("【机制】");
            }
            case HISTORY -> {
                s.add("【历史】");
                s.add("【冷知识】");
            }
            default -> {
                // GENERAL 不过滤，返回空集合但由调用方用 kind==GENERAL 放行
            }
        }
        return s;
    }

    private static String collapseBlankLines(String s) {
        return s.replaceAll("\\n{3,}", "\n\n").trim();
    }

    private static void appendLines(StringBuilder out, List<String> lines, int budget) {
        for (String line : lines) {
            if (out.length() >= budget) {
                out.append("\n（资料已截断）");
                return;
            }
            if (!line.isBlank()) {
                out.append(line).append('\n');
            }
        }
    }

    private static String extractTitle(String prepared) {
        for (String line : prepared.split("\\R")) {
            if (line.startsWith("【条目】")) {
                return line.substring("【条目】".length()).trim();
            }
        }
        return "Wiki";
    }
}
