package com.tongyongfanyi.wiki;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 百科/网页抓取器。<b>只在玩家主动提问时才发请求</b>（打开界面、启动、进游戏都不联网）。
 *
 * <p>两种问答模式：
 * <ul>
 *   <li>{@code hypixel}：Hypixel SkyBlock 社区百科（{@code hypixelskyblock.minecraft.wiki}）；</li>
 *   <li>{@code minecraft}：<b>我的世界通用</b>——聚合多个公开百科 + 网页搜索，
 *       不绑定单一站点。中文百科走 {@code zh.minecraft.wiki}，英文走 {@code minecraft.wiki}，
 *       都失败时最后兜底 Bing 网页搜索（带相关性过滤）。</li>
 * </ul>
 *
 * <p><b>为什么不用普通浏览器 UA</b>：{@code minecraft.wiki} 有 Cloudflare，浏览器 UA 会拿到
 * "Please wait" 挑战页（403）；用标识性的 bot UA + Accept: application/json 则正常返回 JSON。
 * 已实测确认。
 *
 * <p>一次提问的流程：
 * <ol>
 *   <li>对每个搜索词调 {@code list=search} 拿候选标题；通用模式对每个词同时搜中/英两个百科；</li>
 *   <li>合并去重，含 Update/Changelog 的标题降权；</li>
 *   <li>最多取 6 篇，逐篇调 {@code prop=extracts} 拿正文；</li>
 *   <li>全部百科都失败时，通用模式退到 Bing RSS 网页搜索，摘要做相关性过滤后当资料。</li>
 * </ol>
 * 正文清洗/限长交给 {@link WikiPreprocessor}，本类只管拿回原始文本。
 */
public final class WikiFetcher {
    private static final Logger LOGGER = LoggerFactory.getLogger("tongyongfanyi-wiki");
    private static final Gson GSON = new Gson();

    /** Hypixel SkyBlock 百科：主域名 + 备用域名（备用会 302 到主站，国内有时反而能连） */
    private static final String[] HOSTS_HYPIXEL = {
            "https://hypixelskyblock.minecraft.wiki",
            "https://hysb.wiki"
    };
    /** 我的世界通用·英文官方百科 */
    private static final String[] HOSTS_MC_EN = {
            "https://minecraft.wiki"
    };
    /** 我的世界通用·中文官方百科（搜中文词命中率高很多） */
    private static final String[] HOSTS_MC_ZH = {
            "https://zh.minecraft.wiki"
    };

    /** 标识性 UA：绕过 minecraft.wiki 的 Cloudflare 浏览器挑战（实测可用） */
    private static final String USER_AGENT =
            "TYFYWikiBot/1.0 (Minecraft mod wiki assistant; low-volume personal queries)";

    /** 当前模式：hypixel / minecraft */
    private static volatile String mode = "hypixel";

    public static void setMode(String m) {
        mode = (m == null || !"minecraft".equalsIgnoreCase(m)) ? "hypixel" : "minecraft";
    }

    public static String mode() {
        return mode;
    }

    private static boolean isMc() {
        return "minecraft".equals(mode);
    }

    /** 单篇正文最多读多少字符：防御异常超长条目 */
    private static final int MAX_RAW_CHARS = 40_000;
    /** 一次提问最多抓几篇 */
    private static final int MAX_PAGES = 8;
    /** 每个搜索词最多取几个候选标题 */
    private static final int HITS_PER_QUERY = 5;

    /**
     * 直连客户端：绕过系统代理。
     *
     * <p>游戏 JVM 常带 {@code -Djava.net.useSystemProxies=true}，此时默认 HttpClient 会走
     * Windows 系统代理。实测某些本地代理连 Hypixel Wiki 会直接失败（HTTP 000），而直连是通的；
     * 反过来也有玩家必须靠代理才能联网。所以 Wiki 请求一律「直连优先」，直连失败再回退到走代理，
     * 两种网络环境都能用。
     */
    private static final HttpClient HTTP_DIRECT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            // 强制直连：自定义 ProxySelector 永远返回 NO_PROXY，绕过系统代理。
            // （不用 ProxySelector.of(...)，那是要传地址的重载，且各 JDK 版本签名不一。）
            .proxy(new java.net.ProxySelector() {
                @Override
                public java.util.List<java.net.Proxy> select(java.net.URI uri) {
                    return java.util.List.of(java.net.Proxy.NO_PROXY);
                }

                @Override
                public void connectFailed(java.net.URI uri, java.net.SocketAddress sa, java.io.IOException ioe) {
                }
            })
            .build();
    /** 走系统代理的客户端，作为直连失败时的兜底 */
    private static final HttpClient HTTP_PROXY = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static volatile int preferredHost = 0;

    /**
     * 直连优先发请求：先用绕开系统代理的客户端，失败（异常 / 非 2xx）再用走系统代理的客户端重试。
     * 这样无论玩家的网络是「能直连但代理挡路」还是「必须走代理」，都能拿到结果。
     */
    private static HttpResponse<String> send(HttpRequest req) throws IOException, InterruptedException {
        try {
            HttpResponse<String> r = HTTP_DIRECT.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (r.statusCode() >= 200 && r.statusCode() < 300) {
                return r;
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("直连失败，改走系统代理：{}", e.toString());
        }
        return HTTP_PROXY.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private WikiFetcher() {
    }

    /** 一篇资料：标题 + 纯文本正文 + 来源链接（可空）。 */
    public record Page(String title, String extract, String url) {
        public Page(String title, String extract) {
            this(title, extract, "");
        }
    }

    /**
     * 按多个搜索词抓取资料。<b>阻塞方法</b>，调用方负责放到后台线程。
     *
     * @param queries 搜索词（hypixel 模式是英文专名；通用模式可能中英混合）
     * @param listener 进度回调，可为 null
     */
    public static List<Page> fetch(List<String> queries, Consumer<String> listener) {
        List<Page> out = new ArrayList<>();
        if (queries == null || queries.isEmpty()) {
            return out;
        }

        if (isMc()) {
            fetchMc(queries, listener, out);
        } else {
            fetchByHosts(HOSTS_HYPIXEL, queries, listener, out);
        }
        return out;
    }

    /**
     * 网页搜索（降级路线之一）：不查百科，直接从 Bing 搜更广的网页。
     *
     * <p>由问答引擎在"百科文章答不上来"时按优先级调用，与 API 求助并列。
     * 实测 Bing 中文语义相关性差，已做核心词过滤，避免把无关网页喂给小模型。
     */
    public static List<Page> fetchWeb(List<String> queries, Consumer<String> listener) {
        say(listener, "百科没答上，正在从网上搜索…");
        return fetchWebFallback(queries, listener);
    }

    /** 通用模式：同一批词分别搜中文 + 英文百科，合并结果 */
    private static void fetchMc(List<String> queries, Consumer<String> listener, List<Page> out) {
        // 中文词搜中文百科，英文词搜英文百科；为避免漏，每个词两个百科都试，
        // 但把该词优先投给更可能命中的那个（含中文 → 中文百科优先）。
        for (String q : queries) {
            if (q == null || q.isBlank()) {
                continue;
            }
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            boolean chinese = containsChinese(q);
            String[] zhFirst = chinese
                    ? new String[]{"zh", "en"} : new String[]{"en", "zh"};
            for (String which : zhFirst) {
                String[] hosts = "zh".equals(which) ? HOSTS_MC_ZH : HOSTS_MC_EN;
                for (String t : searchTitles(hosts, q)) {
                    addTitleIfUseful(q, t);
                }
            }
        }

        List<String> ordered = deprioritizeNoise(candidateTitles);
        candidateTitles.clear();
        int n = Math.min(MAX_PAGES, ordered.size());
        for (int i = 0; i < n; i++) {
            String title = ordered.get(i);
            String host = titleHost.getOrDefault(title, HOSTS_MC_EN[0]);
            say(listener, "正在阅读百科：" + title + "（" + (i + 1) + "/" + n + "）");
            String extract = fetchExtract(new String[]{host}, title);
            if (extract != null && !extract.isBlank()) {
                out.add(new Page(title, trim(extract), wikiPageUrl(host, title)));
            }
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
        }
    }

    /** Hypixel 模式（以及通用模式的搜词阶段共用）：按一组 host 抓 */
    private static void fetchByHosts(String[] hosts, List<String> queries,
                                     Consumer<String> listener, List<Page> out) {
        Set<String> titles = new LinkedHashSet<>();
        for (String q : queries) {
            if (q == null || q.isBlank()) {
                continue;
            }
            say(listener, "正在搜索 Wiki：" + q);
            for (String t : searchTitles(hosts, q)) {
                titles.add(t);
                titleHost.putIfAbsent(t, hosts[0]);
            }
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
        }
        List<String> ordered = deprioritizeNoise(titles);
        int n = Math.min(MAX_PAGES, ordered.size());
        for (int i = 0; i < n; i++) {
            String title = ordered.get(i);
            String host = titleHost.getOrDefault(title, hosts[0]);
            say(listener, "正在阅读 Wiki：" + title + "（" + (i + 1) + "/" + n + "）");
            String extract = fetchExtract(new String[]{host}, title);
            if (extract != null && !extract.isBlank()) {
                out.add(new Page(title, trim(extract), wikiPageUrl(host, title)));
            }
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
        }
        titleHost.clear();
    }

    // 搜词阶段累积的候选标题 + 它们来自哪个 host（决定正文去哪取）
    private static final Set<String> candidateTitles = new LinkedHashSet<>();
    private static final java.util.Map<String, String> titleHost = new java.util.HashMap<>();

    private static void addTitleIfUseful(String query, String title) {
        if (title == null || title.isBlank()) {
            return;
        }
        if (candidateTitles.add(title)) {
            titleHost.putIfAbsent(title, containsChinese(query) ? HOSTS_MC_ZH[0] : HOSTS_MC_EN[0]);
        }
    }

    /** 只抓单个标题（MORE 指令用） */
    public static Page fetchOne(String title, Consumer<String> listener) {
        if (title == null || title.isBlank()) {
            return null;
        }
        say(listener, "正在补查：" + title);
        String[] hosts = isMc()
                ? (containsChinese(title) ? HOSTS_MC_ZH : HOSTS_MC_EN)
                : HOSTS_HYPIXEL;
        String extract = fetchExtract(hosts, title.trim());
        if (extract == null || extract.isBlank()) {
            return null;
        }
        return new Page(title.trim(), trim(extract), wikiPageUrl(hosts[0], title.trim()));
    }

    // ------------------------------------------------------------------ 内部

    /** list=search：拿候选标题。两个 API 路径都试（不同站点路径不同）。 */
    private static List<String> searchTitles(String[] hosts, String query) {
        List<String> out = searchTitlesOnce(hosts, query);
        // 精确词搜不到时试一次前缀通配：Hypixel Wiki 条目 Gustave，玩家/模型常拼成 Gustav；
        // 实测 srsearch=Gustav → 0 条，srsearch=Gustav* → 第一条就是 Gustave。
        if (out.isEmpty() && query != null) {
            String q = query.trim();
            if (q.length() >= 3 && q.matches("[A-Za-z0-9' _\\-]+") && !q.endsWith("*")) {
                String wild = q + "*";
                List<String> alt = searchTitlesOnce(hosts, wild);
                if (!alt.isEmpty()) {
                    LOGGER.info("百科搜索「{}」无结果，通配重试「{}」→ {} 条：{}", query, wild, alt.size(), alt);
                    return alt;
                }
            }
        }
        return out;
    }

    private static List<String> searchTitlesOnce(String[] hosts, String query) {
        String q = "action=query&list=search&srsearch=" + enc(query)
                + "&srlimit=" + HITS_PER_QUERY + "&format=json";
        JsonObject json = api(hosts, q);
        if (json == null) {
            LOGGER.info("百科搜索无响应：{}", query);
            return List.of();
        }
        List<String> out = new ArrayList<>();
        try {
            JsonArray hits = json.getAsJsonObject("query").getAsJsonArray("search");
            for (JsonElement e : hits) {
                String title = e.getAsJsonObject().get("title").getAsString();
                if (title != null && !title.isBlank()) {
                    out.add(title);
                }
            }
            LOGGER.info("百科搜索「{}」→ {} 条：{}", query, out.size(), out);
        } catch (Exception e) {
            LOGGER.info("百科搜索结果解析失败（{}）：{}", query, e.toString());
        }
        return out;
    }

    /** prop=extracts：拿纯文本正文 */
    private static String fetchExtract(String[] hosts, String title) {
        String q = "action=query&prop=extracts&explaintext=1&titles=" + enc(title) + "&format=json";
        JsonObject json = api(hosts, q);
        if (json == null) {
            LOGGER.info("百科正文无响应：{}", title);
            return null;
        }
        try {
            JsonObject pages = json.getAsJsonObject("query").getAsJsonObject("pages");
            for (String key : pages.keySet()) {
                JsonElement v = pages.get(key);
                if (v.isJsonObject() && v.getAsJsonObject().has("extract")) {
                    return v.getAsJsonObject().get("extract").getAsString();
                }
            }
        } catch (Exception e) {
            LOGGER.info("百科正文解析失败（{}）：{}", title, e.toString());
        }
        return null;
    }

    /** 两个路径都试：/api.php（MC 官方 wiki 实测可用）与 /w/api.php（社区 wiki / 部分镜像） */
    private static JsonObject api(String[] hosts, String query) {
        JsonObject json = getJson(hosts, "/api.php?" + query);
        if (json == null) {
            json = getJson(hosts, "/w/api.php?" + query);
        }
        return json;
    }

    /** 请求前睡一小会儿，礼貌限速 */
    private static final long MIN_REQUEST_GAP_MS = 300;
    private static volatile long lastRequestAt = 0;

    private static void throttle() {
        long wait = MIN_REQUEST_GAP_MS - (System.currentTimeMillis() - lastRequestAt);
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastRequestAt = System.currentTimeMillis();
    }

    /** 带多 host + 重试的 GET，成功返回解析好的 JSON */
    private static JsonObject getJson(String[] hosts, String pathAndQuery) {
        int start = Math.min(preferredHost, hosts.length - 1);
        for (int attempt = 0; attempt < 2; attempt++) {
            for (int h = 0; h < hosts.length; h++) {
                String host = hosts[(start + h) % hosts.length];
                String url = host + pathAndQuery;
                try {
                    throttle();
                    HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                            .timeout(Duration.ofSeconds(12))
                            .header("User-Agent", USER_AGENT)
                            .header("Accept", "application/json,text/plain,*/*")
                            .GET()
                            .build();
                    HttpResponse<String> resp = send(req);
                    if (resp.statusCode() != 200) {
                        continue;
                    }
                    String body = resp.body();
                    if (body == null || body.isBlank()) {
                        continue;
                    }
                    JsonObject root = GSON.fromJson(body, JsonObject.class);
                    if (root != null && !root.has("error")) {
                        preferredHost = (start + h) % hosts.length;
                        return root;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                } catch (Exception e) {
                    LOGGER.debug("百科请求失败（{}）：{}", url, e.toString());
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- 网页兜底

    /**
     * 最后兜底：Bing RSS 网页搜索。实测 Bing RSS 中文语义相关性差，
     * 因此只保留"标题或摘要命中查询核心词"的结果，避免把无关网页喂给小模型。
     */
    private static List<Page> fetchWebFallback(List<String> queries, Consumer<String> listener) {
        List<Page> out = new ArrayList<>();
        String[] webHosts = {"https://cn.bing.com", "https://www.bing.com"};
        boolean hypixel = !isMc();
        for (String q : queries) {
            if (q == null || q.isBlank() || out.size() >= 4) {
                continue;
            }
            String[] cores = coreTerms(q);
            // Hypixel 模式下裸英文名会被 Bing 带到无关页面（Gustav → 百度百科「古斯塔夫二世」）。
            // 查询里补上 Hypixel SkyBlock，并在解析时要求结果文本真的出现这两个词之一。
            String searchQ = q;
            if (hypixel) {
                String low = q.toLowerCase(Locale.ROOT);
                if (!low.contains("skyblock") && !low.contains("hypixel")) {
                    searchQ = q + " Hypixel SkyBlock";
                }
            }
            for (String host : webHosts) {
                String url = host + "/search?q=" + enc(searchQ) + "&format=rss";
                try {
                    throttle();
                    HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                            .timeout(Duration.ofSeconds(12))
                            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                            .GET()
                            .build();
                    HttpResponse<String> resp = send(req);
                    String body = resp.body();
                    if (resp.statusCode() != 200 || body == null || body.isBlank()) {
                        continue;
                    }
                    List<Page> parsed = parseRss(body, cores);
                    if (hypixel) {
                        parsed.removeIf(p -> {
                            String t = (p.title() + " " + p.extract()).toLowerCase(Locale.ROOT);
                            return !t.contains("skyblock") && !t.contains("hypixel");
                        });
                    }
                    if (!parsed.isEmpty()) {
                        LOGGER.info("网页搜索「{}」→ {} 条：{}", searchQ, parsed.size(),
                                parsed.stream().map(Page::title).toList());
                        out.addAll(parsed);
                        break; // 这个 host 有结果，不必试另一个
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return out;
                } catch (Exception e) {
                    LOGGER.debug("网页搜索失败（{}）：{}", url, e.toString());
                }
            }
        }
        return out;
    }

    /** 解析 Bing RSS 的 item，按核心词做相关性过滤 */
    private static List<Page> parseRss(String xml, String[] cores) {
        List<Page> out = new ArrayList<>();
        String[] items = xml.split("<item>", -1);
        for (int i = 1; i < items.length && out.size() < 4; i++) {
            String block = items[i].split("</item>")[0];
            String title = xmlTag(block, "title");
            String desc = xmlTag(block, "description");
            String url = xmlTag(block, "link");
            if (title == null || title.isBlank()) {
                continue;
            }
            String text = title + " " + (desc == null ? "" : desc);
            if (!relevant(text, cores)) {
                continue;
            }
            out.add(new Page(decodeEntities(title),
                    decodeEntities(desc == null ? title : desc),
                    decodeEntities(url == null ? "" : url)));
        }
        return out;
    }

    /** 至少命中一个核心词（大小写不敏感）才算相关 */
    private static boolean relevant(String text, String[] cores) {
        if (cores.length == 0) {
            return true;
        }
        String low = text.toLowerCase(Locale.ROOT);
        for (String c : cores) {
            if (!c.isBlank() && low.contains(c.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** 从查询里取核心词：去掉"我的世界/minecraft/怎么/配方"等噪音，留 2~4 字词 */
    private static String[] coreTerms(String q) {
        String s = q.toLowerCase(Locale.ROOT)
                .replaceAll("我的世界|minecraft|请问|一下|怎么|如何|什么|为什么|配方|合成|获取|获得", " ")
                .replaceAll("[\\p{Punct}\\s]+", " ").trim();
        if (s.isBlank()) {
            return new String[]{q.trim()};
        }
        String[] parts = s.split(" ");
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            if (p.length() >= 2) {
                out.add(p);
            }
        }
        return out.isEmpty() ? new String[]{q.trim()} : out.toArray(new String[0]);
    }

    private static String xmlTag(String block, String tag) {
        int a = block.indexOf("<" + tag + ">");
        if (a < 0) {
            // RSS 里 description 可能带 CDATA
            int c = block.indexOf("<" + tag + "><![CDATA[");
            if (c < 0) {
                return null;
            }
            int s = c + ("<" + tag + "><![CDATA[").length();
            int e = block.indexOf("]]>", s);
            return e > s ? block.substring(s, e) : null;
        }
        int s = a + tag.length() + 2;
        int e = block.indexOf("</" + tag + ">", s);
        return e > s ? block.substring(s, e) : null;
    }

    private static String decodeEntities(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
                .replace("\\'", "'").trim();
    }

    // ------------------------------------------------------------------ 工具

    /** Update / Changelog 这类条目对"怎么用"没帮助，排到末尾 */
    private static List<String> deprioritizeNoise(Set<String> titles) {
        List<String> good = new ArrayList<>();
        List<String> noise = new ArrayList<>();
        for (String t : titles) {
            String low = t.toLowerCase(Locale.ROOT);
            if (low.contains("update") || low.contains("changelog")
                    || low.contains("version history") || low.contains("patch notes")) {
                noise.add(t);
            } else {
                good.add(t);
            }
        }
        good.addAll(noise);
        return good;
    }

    private static String wikiPageUrl(String host, String title) {
        String path = title.replace(' ', '_').replace("'", "%27");
        return host + "/w/" + path;
    }

    private static String trim(String s) {
        return s.length() > MAX_RAW_CHARS ? s.substring(0, MAX_RAW_CHARS) : s;
    }

    private static boolean containsChinese(String s) {
        if (s == null) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) {
                return true;
            }
        }
        return false;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static void say(Consumer<String> listener, String msg) {
        if (listener != null) {
            try {
                listener.accept(msg);
            } catch (Throwable ignored) {
                // 进度回调失败不影响抓取
            }
        }
    }
}
