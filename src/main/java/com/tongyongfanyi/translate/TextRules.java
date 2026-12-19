package com.tongyongfanyi.translate;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯文本判定规则。刻意不依赖 Minecraft / ModConfig，方便用独立 main 方法
 * 拿一批「奇怪例子」直接跑，不必每次都进游戏试。
 *
 * <p>只回答两个问题：
 * <ol>
 *   <li>{@link #worthTranslating}：这段正文里有没有「足够多、值得送模型」的外文？</li>
 *   <li>{@link #isDegenerate}：模型输出是不是陷入了复读循环？</li>
 * </ol>
 */
public final class TextRules {
    private TextRules() {
    }

    private static final Pattern SECTION = Pattern.compile("§[0-9A-Za-z]");
    private static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fa5]");
    /** 英文实词：至少两个连续字母 */
    private static final Pattern LATIN_WORD = Pattern.compile("[A-Za-z]{2,}");
    /** 假名/谚文/西里尔/希伯来/阿拉伯/泰文——这些语言没有英文词，必须单独算 */
    private static final Pattern OTHER_SCRIPT = Pattern.compile(
            "[\\u3040-\\u30FF\\u31F0-\\u31FF\\uAC00-\\uD7AF\\u0400-\\u04FF"
                    + "\\u0590-\\u05FF\\u0600-\\u06FF\\u0E00-\\u0E7F]");
    /**
     * 公认的全大写缩写白名单：这些本来就不翻，不算「外文实词」。
     *
     * <p>不能用「^[A-Z]{2,}$ 一律是缩写」——游戏里的喊话标题几乎全是全大写
     * （{@code FIRE SALE}、{@code GIVEAWAY}、{@code AUCTION}），那样会把整句判成
     * 没有外文、永远不翻（截图里 FIRE SALE 没翻就是这个原因）。改成只放行这份白名单，
     * 其余全大写单词一律当实词。
     */
    private static final Set<String> UPPER_ABBREV = Arrays.stream((
            "VIP MVP DPS NPC XP ID UUID API URL GM OP AFK LFG LFM PVP PVE "
                    + "HP MP FPS TPS TB TT FAQ CRIT AO DMG STR DEX INT "
                    + "CEO USA UK EU").split("\\s+"))
            .collect(Collectors.toSet());

    /** 白名单里的全大写缩写（VIP/DPS/XP…）：不算「可翻译的外文实词」 */
    public static boolean isUpperAbbrev(String word) {
        return word != null && UPPER_ABBREV.contains(word);
    }

    /**
     * 正文里有没有「值得送模型」的外文内容。
     *
     * <p>核心改进：含中文不再等于「整行放弃」。以前只要出现一个汉字
     * （{@code anyone have 2 perfectly cut 钻石?}、{@code Press [X] to 打开箱子}），
     * 整行英文就永远停在原文。现在改成「数外文实词」：
     * <ul>
     *   <li>≥2 个英文实词，或出现假名/谚文/西里尔 → 值得翻，含中文也照翻；</li>
     *   <li>只有 1 个英文词且其余是中文 → 多半是 ID/缩写夹在中文里，跳过；</li>
     *   <li>一个英文词都没有 → 没有可翻内容，跳过。</li>
     * </ul>
     *
     * @param body        已剥掉颜色码、URL 的正文
     * @param minLength   配置里的最短长度
     * @param skipChinese 配置的「含中文跳过」开关；false 时只要有一个外文词就翻
     */
    public static boolean worthTranslating(String body, int minLength, boolean skipChinese) {
        if (body == null || body.isBlank()) {
            return false;
        }
        String t = SECTION.matcher(body).replaceAll("").trim();
        if (t.length() < minLength) {
            return false;
        }
        int latin = 0;
        boolean abbrevOnly = true;   // 整句是否「只有白名单缩写」（无任何别的实词）
        boolean hasDigit = false;
        Matcher m = LATIN_WORD.matcher(t);
        while (m.find()) {
            String w = m.group();
            // 白名单只排除「全大写形式」的缩写；小写 vip/hp 是普通词，仍需翻
            boolean upperAbbrev = w.equals(w.toUpperCase(java.util.Locale.ROOT))
                    && UPPER_ABBREV.contains(w);
            if (upperAbbrev) {
                continue;   // 缩写不计实词
            }
            latin++;
            abbrevOnly = false;
        }
        boolean hasLetter = LATIN_WORD.matcher(t).find() || t.matches(".*[A-Za-z].*");
        if (hasLetter && t.matches(".*\\d.*")) {
            hasDigit = true;
            abbrevOnly = false;   // "HP 100 XP 50" 有字母又有数字，是计分板/命令输出，值得翻
        }
        boolean otherScript = OTHER_SCRIPT.matcher(t).find();
        if (latin == 0 && !otherScript && !hasDigit) {
            return false;   // 没有任何外文：纯中文、纯数字、纯装饰符号
        }
        // 全是白名单缩写（如 "VIP"、"DPS" 单独一行）：本来就不翻，跳过，避免白折腾模型。
        // 但 "HP 100 XP 50" 这类带数字的不算，上面已排除。
        if (latin == 0 && !otherScript && abbrevOnly) {
            return false;
        }
        // 中文为主时只要还有 1 个真正的外文实词就翻。"欢迎来到 Hypixel"、"点击 HERE 查看"
        // 过去因 latin<2 被跳过，正是玩家反馈"含英文没翻"的直接原因；多送一次模型远好过
        // 永久漏翻。skipChinese 只保留给「完全没有外文实词」的纯中文行（上面已处理）。
        return true;
    }

    /**
     * 模型是不是进了复读循环。返回 true 表示必须丢弃这次输出。
     *
     * <p>两个信号，都必须「原文里没有同样重复」才生效——否则会把
     * 「原文一长串星号 → 译文照抄」这类合法输出误杀：
     * <ol>
     *   <li>剥掉分隔符后只剩 1~2 种字符且≥12 字（{@code AAAA…}、{@code ★★★…}）；</li>
     *   <li>同一个 3~24 字的短语连续出现≥5 次，且占输出六成以上
     *       （{@code 狩猎该怪物狩猎该怪物…}）。</li>
     * </ol>
     * 单元从 3 字起，避免把 {@code 哈哈哈哈}、{@code 非常非常} 这类合法叠词判死；
     * 单字刷屏交给信号 1，并同样用原文对照排除「原文本来就重复」的情况。
     */
    public static boolean isDegenerate(String source, String out) {
        if (source == null || out == null || out.isEmpty()) {
            return false;
        }
        String s = SECTION.matcher(source).replaceAll("");
        String t = SECTION.matcher(out).replaceAll("");
        // 信号 1：几乎只剩一种字符的无意义刷屏
        String compact = t.replaceAll("[\\s:：,，.。|/\\\\\\-_]+", "");
        if (compact.length() >= 12) {
            Set<Character> kinds = new HashSet<>();
            for (int i = 0; i < compact.length(); i++) {
                kinds.add(compact.charAt(i));
                if (kinds.size() > 2) {
                    break;
                }
            }
            if (kinds.size() <= 2 && !sourceHasCharRun(s, compact.charAt(0))) {
                return true;
            }
        }
        // 信号 2：短语级复读。滑动窗口数频次，而不是「尾部对齐」——
        // 后者遇到「collect logs collect logs …」这种带尾空格的重复会错位漏判。
        int n = t.length();
        // 循环条件 unit*5<=n（unit≥3）已经保证至少 15 字，这里的提前返回只是省一次建表
        if (n < 15) {
            return false;
        }
        for (int unit = 3; unit <= 24 && unit * 5 <= n; unit++) {
            java.util.Map<String, Integer> freq = new java.util.HashMap<>();
            for (int i = 0; i + unit <= n; i++) {
                String sub = t.substring(i, i + unit);
                freq.merge(sub, 1, Integer::sum);
            }
            for (java.util.Map.Entry<String, Integer> e : freq.entrySet()) {
                String unitText = e.getKey();
                int count = e.getValue();
                if (count >= 5 && count * unit >= n * 0.6
                        && hasWordChar(unitText)
                        && !sourceHasRepeat(s, unitText)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasWordChar(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c) || CJK.matcher(String.valueOf(c)).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 原文里这个字符本来就出现≥8 次。不要求连续：Hypixel 的分隔线常写成
     * 「★ ★ ★ ★」，模型译文会压成「★★★★」，按「连续」判定会误杀成复读。
     */
    private static boolean sourceHasCharRun(String source, char c) {
        int total = 0;
        for (int i = 0; i < source.length(); i++) {
            if (source.charAt(i) == c && ++total >= 8) {
                return true;
            }
        }
        return false;
    }

    /** 原文里这个短语本来就重复≥3 次（原文就重复的东西，译文照抄不算复读） */
    private static boolean sourceHasRepeat(String source, String unit) {
        int count = 0;
        for (int i = 0; i + unit.length() <= source.length(); i++) {
            if (source.startsWith(unit, i)) {
                count++;
                if (count >= 3) {
                    return true;
                }
                i += unit.length() - 1;
            }
        }
        return false;
    }
}
