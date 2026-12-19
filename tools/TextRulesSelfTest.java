import com.tongyongfanyi.translate.TextRules;

/**
 * TextRules 离线自测：不进游戏、不需要模型，直接拿边界例子跑规则。
 * 编译：javac -encoding UTF-8 -d /tmp/tyfy-rules src/.../TextRules.java tools/TextRulesSelfTest.java
 * 运行：java -cp /tmp/tyfy-rules TextRulesSelfTest
 */
public class TextRulesSelfTest {
    private static int pass = 0;
    private static int fail = 0;

    private static void check(String name, boolean actual, boolean expected) {
        boolean ok = actual == expected;
        if (ok) {
            pass++;
        } else {
            fail++;
        }
        System.out.printf("%s %-46s 实际=%-5s 期望=%s%n",
                ok ? "PASS" : "FAIL", name, actual, expected);
    }

    private static void translate(String name, String text, boolean expected) {
        check("翻? " + name, TextRules.worthTranslating(text, 3, true), expected);
    }

    private static void degenerate(String name, String source, String out, boolean expected) {
        check("复读? " + name, TextRules.isDegenerate(source, out), expected);
    }

    public static void main(String[] args) {
        System.out.println("=== worthTranslating：含中文/混排/装饰 ===");
        // 上一轮「钻石」那类：原文是英文为主夹一个中文词 —— 必须翻
        translate("英文为主+中文术语", "anyone have 2 perfectly cut 钻石?", true);
        translate("动词短语+中文", "Press [X] to 打开箱子", true);
        translate("多个英文词+一处中文", "hello world 你好", true);
        translate("英文句尾带中文语气", "You sold 硬石 x36 for 36 硬币", true);
        // 中文为主但夹着外文实词：宁可多送一次模型，也不要永久漏翻（用户反馈"含英文没翻"）
        translate("中文为主+一个专名", "12 年 Hypixel 老兵", true);
        translate("纯中文", "你已经抵达主城", false);
        translate("中文夹一个普通词", "打开 Settings 界面", true);
        translate("欢迎来到 Hypixel", "欢迎来到 Hypixel", true);
        translate("点击 HERE 查看", "点击 HERE 查看", true);
        // 白名单缩写必须排除，但带数字的计分板/命令输出要翻
        translate("HP 100 XP 50", "HP 100 XP 50", true);
        translate("FPS 60 TPS 20", "FPS 60 TPS 20", true);
        translate("只有缩写 VIP", "VIP", false);
        translate("小写 vip 是普通词", "vip 玩家加入", true);
        // 无任何外文
        translate("纯装饰星号串", "★★★★★★★★★★★★★★★★", false);
        translate("纯数字", "12345678", false);
        translate("只有缩写", "VIP", false);
        // 假名/谚文/西里尔没有英文词，也必须翻
        translate("纯日文假名", "こんにちは世界", true);
        translate("韩文", "안녕하세요", true);
        translate("俄文", "Привет мир", true);
        // 全大写喊话标题：不是缩写，必须翻（截图里 FIRE SALE 漏翻的原因）
        translate("全大写 FIRE SALE", "FIRE SALE", true);
        translate("全大写 GIVEAWAY", "GIVEAWAY EVENT NOW", true);
        translate("全大写 RAFFLE", "SNOWGLOBE RAFFLE", true);
        translate("全大写缩写白名单", "VIP MVP NPC", false);
        translate("全大写缩写夹中文", "VIP 玩家加入", false);
        // 截图原文与词表替换后的半译文：都必须继续送翻
        translate("截图原文1", "Selling multiple items for a limited time!", true);
        translate("截图半译文1", "Selling multiple 物品 for a limited 时间!", true);
        translate("截图半译文2", "Snowglobe Greenhouse 皮肤 (1,521 left)", true);
        translate("截图半译文3", "To 伊丽莎白 in the next 3d 21h 36m to grab yours!", true);
        // 关掉「含中文跳过」时，只要一个词也翻
        check("关闭含中文跳过时一字也翻",
                TextRules.worthTranslating("打开 Settings 界面", 3, false), true);

        System.out.println();
        System.out.println("=== isDegenerate：长串星号 / 复读 / 合法叠词 ===");
        // 用户说的「一长串星」：原文就是装饰，译文照抄，绝不能判复读丢弃
        String stars = "★★★★★★★★★★★★★★★★";
        degenerate("长串星号照抄", stars, stars, false);
        degenerate("长串星号+颜色码", "§6" + stars, "§6" + stars, false);
        degenerate("星号分隔线", "✦ ✦ ✦ ✦ ✦ ✦ ✦ ✦", "✦ ✦ ✦ ✦ ✦ ✦ ✦ ✦", false);
        degenerate("下划线分隔线", "▬▬▬▬▬▬▬▬▬▬▬▬", "▬▬▬▬▬▬▬▬▬▬▬▬", false);
        // 真复读必须抓住
        degenerate("短语刷屏 50 次", "hi", "狩猎该怪物".repeat(50), true);
        degenerate("A 刷屏", "Welcome", "A".repeat(40), true);
        degenerate("A:A:AA 式刷屏", "hi", "A:A:AA:AAAA:AAAAAA".repeat(4), true);
        degenerate("英文短语复读", "hello", "collect logs collect logs collect logs collect logs collect logs", true);
        // 合法输出不能误杀
        degenerate("正常译文", "Anyone have diamonds?", "有人有钻石吗？", false);
        degenerate("合法叠词哈哈", "hahahaha", "哈哈哈哈哈哈哈哈", false);
        degenerate("合法叠词非常", "very very", "非常非常非常非常", false);
        degenerate("短句重复 2 次", "hello world", "你好世界你好世界", false);
        degenerate("长句但内容不同", "a".repeat(100), "译文内容各不相同没有复读".repeat(2), false);
        // 原文本来就重复：译文照抄不算复读
        degenerate("原文本身重复的词表", "钻石 钻石 钻石 钻石 钻石",
                "钻石 钻石 钻石 钻石 钻石", false);
        // 刁钻边界：原文带空格的星号被压成连排、星号夹英文、A 带空格刷屏
        degenerate("空格星号被压成连排", "★ ★ ★ ★ ★ ★ ★ ★ ★ ★",
                "★★★★★★★★★★", false);
        degenerate("星号夹英文照抄", "★★ Welcome to Hypixel ★★",
                "★★ 欢迎来到 Hypixel ★★", false);
        degenerate("A 带空格刷屏", "hi", "A A A A A A A A A A A A", true);
        degenerate("颜色码+短语复读", "hi",
                "§a狩猎该怪物 §a狩猎该怪物 §a狩猎该怪物 §a狩猎该怪物 §a狩猎该怪物", true);

        System.out.println();
        System.out.printf("合计：%d 通过，%d 失败%n", pass, fail);
        if (fail > 0) {
            System.exit(1);
        }
    }
}
