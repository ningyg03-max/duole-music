package com.minis.music.net;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.minis.music.data.Track;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 联网补全：歌词 + 封面。
 *
 * 只在用户明确点击时才发请求，不后台偷偷跑。
 * 抓到的封面和歌词只进应用缓存，<b>不写回音频文件</b>。
 *
 * 来源：
 *   歌词 —— LRCLIB（开放库，无版权过滤，周杰伦这类都有）
 *   封面 —— iTunes 多区商店（tw/hk/us/sg/jp），华语歌在 tw/hk 命中率最高
 */
public final class NetFetch {

    private static final String UA = "LocalMusic/1.0 (Android)";
    private static final int TIMEOUT = 15000;
    private static final Pattern VERSION_TAG = Pattern.compile(
            "(live|伴奏|钢琴|吉他|女声|男声|深情|remix|dj|翻唱|纯音乐|原唱|cover"
                    + "|instrumental|acoustic|demo|slowed|sped up|版)", Pattern.CASE_INSENSITIVE);
    private static final String[] REGIONS = {"tw", "hk", "us", "sg", "jp"};

    public static class Result {
        public String lyrics;
        public String lyricSource = "";
        public Bitmap cover;
        public String coverSource = "";
        /** true 表示这是歌手写真（不是专辑封面）——界面要说清楚 */
        public boolean coverIsArtistPhoto;
        public String coverUrl = "";
        public String matched = "";
        public String error;

        // 回填用：匹配到的元信息（可能和本地不一样，比如本地"未知艺人"）
        public String title = "";
        public String artist = "";
        public String album = "";
        public int trackNo;
        public int year;
    }

    private NetFetch() {}

    /** 同步执行，调用方必须放在后台线程 */
    public static Result fetch(Track t) {
        Result r = new Result();
        if (t == null) {
            r.error = "没有曲目";
            return r;
        }
        String title = t.displayTitle();
        String artist = t.artist == null ? "" : t.artist.trim();
        String album = t.album == null ? "" : t.album.trim();
        String query = (title + " " + artist).trim();
        boolean wantVersion = VERSION_TAG.matcher(t.nameOnly()).find();

        // 1) 歌词：LRCLIB
        try {
            LrclibHit hit = searchLrclib(query, title, artist, wantVersion);
            if (hit == null && containsCjk(query)) {
                // LRCLIB 的中文歌多按繁体收录
                String trad = Chinese.toTraditional(query);
                if (!trad.equals(query)) {
                    hit = searchLrclib(trad, title, artist, wantVersion);
                }
            }
            if (hit == null && album.length() > 0) {
                hit = searchLrclib((album + " " + artist).trim(), title, artist, wantVersion);
            }
            if (hit != null && !isUsableLyric(hit.lyrics)) {
                hit = null;      // 内容无效（如 "null"）当没找到
            }
            if (hit != null) {
                r.lyrics = hit.lyrics;
                r.lyricSource = "LRCLIB";
                r.matched = hit.artist + " - " + hit.title;
                if (r.title.length() == 0) r.title = hit.title;
                if (r.artist.length() == 0) r.artist = hit.artist;
            }
        } catch (Throwable e) {
            r.error = "歌词查询失败：" + shortMsg(e);
        }

        // 1b) 兜底：LRCLIB 没结果时查网易云
        //
        // 为什么必须有这一步：LRCLIB 是社区库，中文歌覆盖不全，
        // 而且经常回 503「ServerOverloaded」——单纯靠它会有相当比例搜不到。
        // 网易云的中文曲库覆盖好得多，且歌词接口不需要登录。
        if (r.lyrics == null) {
            try {
                NeHit ne = searchNeteaseLyric(query, title, artist, wantVersion);
                if (ne == null && containsCjk(query)) {
                    String trad = Chinese.toTraditional(query);
                    if (!trad.equals(query)) {
                        ne = searchNeteaseLyric(trad, title, artist, wantVersion);
                    }
                }
                if (ne == null && album.length() > 0) {
                    ne = searchNeteaseLyric((album + " " + artist).trim(),
                            title, artist, wantVersion);
                }
                if (ne != null && !isUsableLyric(ne.lyric)) {
                    ne = null;
                }
                if (ne != null) {
                    r.lyrics = ne.lyric;
                    r.lyricSource = "网易云";
                    if (r.matched.length() == 0) r.matched = ne.artist + " - " + ne.title;
                    if (r.title.length() == 0) r.title = ne.title;
                    if (r.artist.length() == 0) r.artist = ne.artist;
                }
            } catch (Throwable ignored) {
            }
        }

        // 2) 封面：iTunes
        try {
            ItunesHit cover = searchItunes(query, title, artist, wantVersion);
            if (cover != null) {
                r.coverUrl = cover.artUrl;
                r.coverSource = "iTunes-" + cover.region;
                if (r.matched.length() == 0) {
                    r.matched = cover.artist + " - " + cover.title;
                }
                r.title = cover.title;
                r.artist = cover.artist;
                r.album = cover.album;
                r.trackNo = cover.trackNo;
                r.year = cover.year;
                byte[] data = getBytes(cover.artUrl);
                if (data != null && data.length > 1024) {
                    r.cover = BitmapFactory.decodeByteArray(data, 0, data.length);
                }
            }
        } catch (Throwable e) {
            if (r.error == null) r.error = "封面查询失败：" + shortMsg(e);
        }

        // 3) 兜底：专辑封面搜不到时，用歌手写真
        //    不是同一张图，但比灰色音符占位好得多
        if (r.cover == null && artist.length() > 0) {
            try {
                String[] photo = searchArtistPhoto(artist);
                if (photo != null) {
                    byte[] data = getBytes(photo[0]);
                    if (data != null && data.length > 1024) {
                        r.cover = BitmapFactory.decodeByteArray(data, 0, data.length);
                    }
                    if (r.cover != null) {
                        r.coverUrl = photo[0];
                        r.coverSource = "歌手写真";
                        r.coverIsArtistPhoto = true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (r.lyrics == null && r.cover == null && r.error == null) {
            r.error = "没找到这首歌的歌词或封面";
        }
        return r;
    }

    // ---------------------------------------------------------------- LRCLIB
    private static class LrclibHit {
        String title;
        String artist;
        String lyrics;
    }

    private static LrclibHit searchLrclib(String query, String title, String artist,
                                          boolean wantVersion) throws Exception {
        String body = getText("https://lrclib.net/api/search?q=" + enc(query));
        if (body == null || !body.trim().startsWith("[")) return null;
        JSONArray arr = new JSONArray(body);

        LrclibHit best = null;
        double bestScore = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String synced = str(o, "syncedLyrics");
            String plain = str(o, "plainLyrics");
            String text = synced.length() > 0 ? synced : plain;
            if (text.trim().length() == 0) continue;

            double score = score(str(o, "trackName"), str(o, "artistName"),
                    title, artist, wantVersion);
            if (synced.length() > 0) score += 0.03;
            if (score > bestScore) {
                bestScore = score;
                LrclibHit h = new LrclibHit();
                h.title = str(o, "trackName");
                h.artist = str(o, "artistName");
                h.lyrics = text;
                best = h;
            }
        }
        return bestScore >= 0.6 ? best : null;
    }

    /** 歌词内容是否可用（非空、非字面量 "null"） */
    private static boolean isUsableLyric(String lrc) {
        if (lrc == null) return false;
        String t = lrc.trim();
        if (t.length() < 8) return false;
        if ("null".equalsIgnoreCase(t)) return false;
        return !"[]".equals(t) && !"{}".equals(t);
    }

    /**
     * 安全取字符串。
     *
     * 为什么不能直接用 optString(key, "")：
     *   **Android 版 org.json 在值为 JSON null 时返回字符串 "null"**，
     *   而不是 fallback。因为 JSONObject.NULL.toString() == "null"，
     *   而 optString 内部走的是 String.valueOf(...)。
     *   标准 org.json 库不是这个行为 —— 所以沙箱单测测不出来，只在真机炸。
     *
     * 后果：把字面量 "null" 当成歌词写进了 .lrc 文件（4 字节）。
     */
    private static String str(JSONObject o, String key) {
        if (o == null) return "";
        Object v = o.opt(key);
        if (v == null || v == JSONObject.NULL) return "";
        String s = String.valueOf(v);
        return "null".equals(s) ? "" : s;
    }

    // ---------------------------------------------------------------- 网易云歌词
    private static class NeHit {
        String title;
        String artist;
        String lyric;
    }

    /**
     * 用网易云搜歌词（LRCLIB 的兜底源）。
     *
     * 两步：先搜歌拿到 id，再查歌词接口。歌词接口不需要登录，
     * 返回的 lrc.lyric 带 [mm:ss.xx] 时间轴。
     *
     * 打分复用 score()：和 LRCLIB 一样的逻辑（歌名相似 + 歌手相似 + 版本降权），
     * 这样可以保证两个源选出来的候选质量一致。
     */
    private static NeHit searchNeteaseLyric(String query, String title, String artist,
                                            boolean wantVersion) {
        String searchUrl = "https://music.163.com/api/search/get/web?"
                + "type=1&limit=10&s=" + enc(query);
        String body = getText(searchUrl);
        if (body == null || !body.startsWith("{")) return null;

        JSONObject root;
        try {
            root = new JSONObject(body);
        } catch (Throwable e) {
            return null;
        }
        JSONObject result = root.optJSONObject("result");
        if (result == null) return null;
        JSONArray songs = result.optJSONArray("songs");
        if (songs == null) return null;

        long bestId = 0;
        String bestTitle = null, bestArtist = null;
        double bestScore = 0;
        for (int i = 0; i < songs.length(); i++) {
            JSONObject o = songs.optJSONObject(i);
            if (o == null) continue;
            String ct = str(o, "name");
            StringBuilder ca = new StringBuilder();
            JSONArray arr = o.optJSONArray("artists");
            if (arr != null) {
                for (int k = 0; k < arr.length(); k++) {
                    JSONObject a = arr.optJSONObject(k);
                    if (a == null) continue;
                    if (ca.length() > 0) ca.append('/');
                    ca.append(str(a, "name"));
                }
            }
            double sc = score(ct, ca.toString(), title, artist, wantVersion);
            if (sc > bestScore) {
                bestScore = sc;
                bestId = o.optLong("id", 0);
                bestTitle = ct;
                bestArtist = ca.toString();
            }
        }
        // 门槛 0.6：和封面的歌手写真一样，不给"可能匹配"的结果
        if (bestId == 0 || bestScore < 0.6) return null;

        String lyricUrl = "https://music.163.com/api/song/lyric?id=" + bestId
                + "&lv=1&kv=0&tv=0";
        String lb = getText(lyricUrl);
        if (lb == null) return null;
        try {
            JSONObject lr = new JSONObject(lb);
            JSONObject lrcObj = lr.optJSONObject("lrc");
            String text = lrcObj == null ? "" : str(lrcObj, "lyric");
            if (text.trim().length() == 0) return null;
            NeHit h = new NeHit();
            h.title = bestTitle;
            h.artist = bestArtist;
            h.lyric = text;
            return h;
        } catch (Throwable e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- iTunes
    private static class ItunesHit {
        String title;
        String artist;
        String album;
        String artUrl;
        String region;
        int trackNo;
        int year;
    }

    private static ItunesHit searchItunes(String query, String title, String artist,
                                          boolean wantVersion) throws Exception {
        List<String> queries = new ArrayList<>();
        queries.add(query);
        if (containsCjk(query)) {
            String trad = Chinese.toTraditional(query);
            if (!trad.equals(query)) queries.add(trad);
        }

        for (String q : queries) {
            for (String region : REGIONS) {
                String body = getText("https://itunes.apple.com/search?term=" + enc(q)
                        + "&entity=song&limit=12&country=" + region);
                if (body == null) continue;
                JSONObject root = new JSONObject(body);
                JSONArray arr = root.optJSONArray("results");
                if (arr == null) continue;

                ItunesHit best = null;
                double bestScore = 0;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String art = str(o, "artworkUrl100");
                    if (art.length() == 0) continue;
                    double score = score(str(o, "trackName"),
                            str(o, "artistName"), title, artist, wantVersion);
                    if (score > bestScore) {
                        bestScore = score;
                        ItunesHit h = new ItunesHit();
                        h.title = str(o, "trackName");
                        h.artist = str(o, "artistName");
                        h.album = str(o, "collectionName");
                        h.trackNo = o.optInt("trackNumber", 0);
                        h.region = region;
                        String date = str(o, "releaseDate");
                        if (date.length() >= 4) {
                            try {
                                h.year = Integer.parseInt(date.substring(0, 4));
                            } catch (Exception ignored) {}
                        }
                        h.artUrl = art.replace("/100x100bb.", "/800x800bb.");
                        best = h;
                    }
                }
                if (best != null && bestScore >= 0.6) return best;
            }
        }
        return null;
    }

    /**
     * 单条候选的原始得分（不含重复命中加成和跨区加成）。
     * 抽成纯函数是为了能单测 —— 这块逻辑改错过两次（时长信号、版本标签惩罚）。
     *
     * @param titleSim   歌名相似度（0..1）
     * @param candDur    候选时长（秒），0 表示未知
     * @param localDur   本地时长（秒），0 表示未知
     * @param isVersion  候选标题带 (Live)/(伴奏)/(女声版) 等
     * @param inLibrary  候选艺人是否已在曲库里
     */
    public static double scoreOne(double titleSim, int candDur, int localDur,
                                  boolean isVersion, boolean inLibrary) {
        double sc = titleSim;
        boolean durMatch = false;
        if (localDur > 0 && candDur > 0) {
            int gap = Math.abs(candDur - localDur);
            if (gap <= 1) {
                sc += 0.90;
                durMatch = true;
            } else if (gap <= 3) {
                sc += 0.65;
                durMatch = true;
            } else if (gap <= 7) {
                sc += 0.30;
            } else if (gap <= 15) {
                sc += 0.08;
            } else if (gap > 40) {
                sc -= 0.55;
            }
        }
        // 版本标签只在时长对不上时才降权：时长精确对上说明是同一条录音
        if (isVersion && !durMatch) sc *= 0.55;
        if (inLibrary) sc += 1.5;
        return sc;
    }

    /** 同一艺人多次命中后的最终分：取原始最高分 + 很小的重复加成（不能自乘） */
    public static double aggregate(double bestRaw, int hits) {
        return bestRaw + 0.06 * Math.min(3, Math.max(0, hits - 1));
    }

    /** 跨地区加成：同一首歌在多个地区商店都上架，说明是正式发行版 */
    public static double regionBonus(int regions) {
        if (regions >= 3) return 0.22;
        if (regions == 2) return 0.12;
        return 0.0;
    }

    // ---------------------------------------------------------------- 只有歌名时怎么找艺人
    /**
     * 只知道歌名时找艺人。用「多候选投票 + 时长匹配」，比单看第一个结果可靠得多。
     *
     * 为什么不能只看第一个结果：搜「晴天」会同时返回周杰伦、各种翻唱、钢琴版、
     * 女声版……按纯标题相似度它们全是 1.0 分，第一个正好是翻唱就错到底。
     *
     * 三个信号叠加：
     *   1. 出现频次 —— 原唱会被大量翻唱版本"引用"到 artistName 里，
     *      但更直接的是：同一个艺人反复出现在搜索结果里，说明它是这首歌的主流归属
     *   2. 时长接近度 —— 本地文件的时长是硬信号，差 30 秒以上基本不是同一版本
     *   3. 标题精确度 —— 完全等于歌名的优先于「晴天 (深情版)」
     */
    public static class ArtistCandidate {
        public String artist = "";
        public String title = "";
        public String album = "";
        public int durationSec;
        public int trackNo;
        public int year;
        public double score;
        public String source = "";
        public int hits;          // 这个艺人出现了几次
        /** 原始最高分（不含重复命中和跨区加成），避免加分在累积时自乘 */
        public double bestRaw;
        public java.util.Set<String> regions = new java.util.HashSet<>();

        public String describe() {
            StringBuilder sb = new StringBuilder();
            sb.append(artist).append("  ").append(title);
            if (durationSec > 0) sb.append("  ").append(fmtDur(durationSec));
            if (album.length() > 0) sb.append("  · ").append(album);
            return sb.toString();
        }
    }

    private static String fmtDur(int sec) {
        return (sec / 60) + ":" + (sec % 60 < 10 ? "0" : "") + (sec % 60);
    }

    /**
     * 按歌名（可带专辑名辅助）查艺人候选，按可信度排序返回。
     *
     * @param title       本地歌名
     * @param albumHint   本地专辑名（可为空，能显著提高准确率）
     * @param durationMs  本地文件时长（毫秒，0 表示未知）
     */
    public static List<ArtistCandidate> findArtistsByTitle(String title, String albumHint,
                                                           int durationMs) {
        return findArtistsByTitle(title, albumHint, durationMs, null);
    }

    /**
     * @param knownArtists 曲库里已有的艺人名。候选艺人如果在里面，大幅加分 ——
     *                     「你已经有这个人的歌」是最强的一致性证据，
     *                     比 iTunes 的地区数量可靠得多（全球发行的翻唱也会出现在多个区）。
     */
    public static List<ArtistCandidate> findArtistsByTitle(String title, String albumHint,
                                                           int durationMs,
                                                           java.util.Set<String> knownArtists) {
        List<ArtistCandidate> out = new ArrayList<>();
        if (title == null || title.trim().length() == 0) return out;
        long localSec = durationMs > 0 ? durationMs / 1000 : 0;

        List<String> queries = new ArrayList<>();
        String clean = stripVersionTags(title);
        queries.add(clean);
        if (clean.length() != title.length()) queries.add(title);   // 带版本后缀的也查一次
        if (albumHint != null && albumHint.trim().length() > 0
                && !"未知专辑".equals(albumHint.trim())) {
            queries.add(clean + " " + albumHint.trim());
        }
        String trad = Chinese.toTraditional(clean);
        if (!trad.equals(clean)) queries.add(trad);

        // 用 artist 聚合，累计分数
        java.util.Map<String, ArtistCandidate> pool = new java.util.HashMap<>();

        for (String q : queries) {
            for (String region : new String[]{"tw", "hk", "us"}) {
                String body = getText("https://itunes.apple.com/search?term=" + enc(q)
                        + "&entity=song&limit=25&country=" + region);
                if (body == null) continue;
                JSONArray arr;
                try {
                    arr = new JSONObject(body).optJSONArray("results");
                } catch (Exception e) {
                    continue;
                }
                if (arr == null) continue;

                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String ct = str(o, "trackName");
                    String ca = str(o, "artistName");
                    if (ct.length() == 0 || ca.length() == 0) continue;

                    double st = similar(clean, ct);
                    if (st < 0.55) continue;          // 歌名都不像，直接丢

                    double sc = st;

                    // 时长匹配（本地有时长才有意义）
                    int sec = 0;
                    if (o.has("trackTimeMillis")) {
                        sec = o.optInt("trackTimeMillis", 0) / 1000;
                    }
                    boolean durMatch = false;
                    if (localSec > 0 && sec > 0) {
                        long gap = Math.abs(sec - localSec);
                        // 时长是最强的判别信号：同一录音在不同平台上时长一致，
                        // 翻唱/现场/剪辑版本几乎不可能刚好对上
                        if (gap <= 1) {
                            sc += 0.90;
                            durMatch = true;
                        } else if (gap <= 3) {
                            sc += 0.65;
                            durMatch = true;
                        } else if (gap <= 7) {
                            sc += 0.30;
                        } else if (gap <= 15) {
                            sc += 0.08;
                        } else if (gap > 40) {
                            sc -= 0.55;
                        }
                    }

                    // 版本标签（Live/伴奏/女声版）只在时长对不上时才降权。
                    // 时长精确对上说明是同一条录音，iTunes 上标 "(Live)" 可能只是发行方
                    // 那样写，不该因为标签就把正确答案压下去。
                    if (!durMatch && VERSION_TAG.matcher(ct).find()) sc *= 0.55;

                    // 专辑名对上再加分
                    String album = str(o, "collectionName");
                    if (albumHint != null && albumHint.trim().length() > 0
                            && album.length() > 0
                            && similar(albumHint, album) > 0.7) {
                        sc += 0.35;
                    }

                    int trackNo = o.optInt("trackNumber", 0);
                    int year = 0;
                    String date = str(o, "releaseDate");
                    if (date.length() >= 4) {
                        try {
                            year = Integer.parseInt(date.substring(0, 4));
                        } catch (Exception ignored) {}
                    }

                    // 曲库里已有的艺人 → 大幅加分
                    if (knownArtists != null && matchesKnown(ca, knownArtists)) {
                        sc += 1.5;
                    }

                    ArtistCandidate c = pool.get(ca);
                    if (c == null) {
                        c = new ArtistCandidate();
                        c.artist = ca;
                        c.title = ct;
                        c.album = album;
                        c.durationSec = sec;
                        c.trackNo = trackNo;
                        c.year = year;
                        c.bestRaw = sc;
                        c.score = sc;
                        c.source = "iTunes-" + region;
                        c.hits = 1;
                        c.regions.add(region);
                        pool.put(ca, c);
                    } else {
                        c.hits++;
                        c.regions.add(region);
                        // ★ 关键：用 bestRaw 累积，不要拿 c.score 去 max。
                        // 拿 c.score 会让每次重复命中都把上一次的加成再算一遍，
                        // 分数呈指数式膨胀（之前就是这么错的）。
                        if (sc > c.bestRaw) {
                            c.bestRaw = sc;
                            c.title = ct;
                            c.album = album;
                            c.durationSec = sec;
                            c.trackNo = trackNo;
                            c.year = year;
                        }
                        c.score = c.bestRaw + 0.06 * Math.min(3, c.hits - 1);
                    }
                }
                try {
                    Thread.sleep(120);
                } catch (InterruptedException ignored) {}
            }
            if (pool.size() >= 8) break;      // 够了，不用继续查
        }

        // 跨地区一致：同一首歌在多个国家/地区的商店都能搜到同一个艺人，
        // 说明是正式发行版而不是某个平台的翻唱
        for (ArtistCandidate c : pool.values()) {
            if (c.regions.size() >= 3) c.score += 0.22;
            else if (c.regions.size() == 2) c.score += 0.12;
        }

        out.addAll(pool.values());
        java.util.Collections.sort(out, new java.util.Comparator<ArtistCandidate>() {
            @Override
            public int compare(ArtistCandidate a, ArtistCandidate b) {
                return Double.compare(b.score, a.score);
            }
        });

        // 只留前几条，且分数不能太低
        List<ArtistCandidate> top = new ArrayList<>();
        for (ArtistCandidate c : out) {
            if (c.score < 0.6) break;
            top.add(c);
            if (top.size() >= 6) break;
        }
        return top;
    }

    /**
     * 候选艺人是否已经在曲库里。
     * 三种情况都算命中：完全相同 / 一方是另一方的一部分（"陳奕迅" vs "陈奕迅"）/
     * 英文名与中文名同时存在于同一条艺人串里（"周杰倫" 与 "Jay Chou" 是同一人不做映射，
     * 只处理繁简和括号）。
     */
    public static boolean matchesKnown(String candidate, java.util.Set<String> known) {
        if (candidate == null || known == null || known.isEmpty()) return false;
        String simp = Chinese.toSimplified(candidate);
        if (simp == null) return false;
        String c = simp.trim().toLowerCase();
        if (c.length() == 0) return false;
        for (String k : known) {
            if (k == null) continue;
            String ks = Chinese.toSimplified(k);
            if (ks == null) continue;
            String n = ks.trim().toLowerCase();
            if (n.length() == 0) continue;
            if (c.equals(n)) return true;
            String cBase = c.replaceAll("[\\s·・&/,，、]", "");
            String nBase = n.replaceAll("[\\s·・&/,，、]", "");
            if (cBase.length() > 0 && nBase.length() > 1
                    && (cBase.equals(nBase) || cBase.contains(nBase) || nBase.contains(cBase))) {
                return true;
            }
        }
        return false;
    }

    /** 去掉文件名里的版本后缀：(Live) 【伴奏】 [女声版] 等 */
    public static String stripVersionTags(String s) {
        if (s == null) return "";
        String x = s.replaceAll("\\([^)]*\\)|（[^）]*）|\\[[^\\]]*\\]|【[^】]*】", " ");
        return x.trim().length() > 0 ? x.trim() : s;
    }

    // ---------------------------------------------------------------- 歌手写真兜底
    /**
     * 按歌手名查写真（网易云 singer 搜索返回 picUrl）。
     *
     * 用途：专辑封面完全搜不到时的最后兜底。
     * 它不是专辑封面，但至少是"这个歌手的图"，
     * 比灰色音符占位好得多 —— 界面上会标注「歌手写真」以免误会。
     *
     * @return {图片URL, 歌手名} 或 null
     */
    private static String[] searchArtistPhoto(String artist) {
        if (artist == null || artist.trim().length() == 0) return null;
        String url = "https://music.163.com/api/search/get/web?type=100&limit=5&s="
                + enc(artist);
        String body = getText(url);
        if (body == null || !body.startsWith("{")) return null;
        try {
            JSONObject root = new JSONObject(body);
            JSONObject result = root.optJSONObject("result");
            if (result == null) return null;
            JSONArray arr = result.optJSONArray("artists");
            if (arr == null) return null;

            String bestPic = null, bestName = null;
            double bestScore = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String name = str(o, "name");
                String pic = str(o, "picUrl");
                if (pic.length() == 0) continue;
                double sc = similar(artist, name);
                if (sc > bestScore) {
                    bestScore = sc;
                    bestPic = pic;
                    bestName = name;
                }
            }
            // 门槛 0.6：不达标就不给，免得把别人的照片当成本歌手
            if (bestScore < 0.6 || bestPic == null) return null;
            String base = bestPic.split("\\?")[0];
            return new String[]{base + "?param=800y800", bestName};
        } catch (Throwable e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- 打分
    private static double score(String ct, String ca, String title, String artist,
                                boolean wantVersion) {
        boolean hasArtist = artist.length() > 0 && ca != null && ca.length() > 0;
        double st = similar(title, ct);
        double sa = hasArtist ? similar(artist, ca) : 0;
        double s = hasArtist ? 0.62 * st + 0.38 * sa : st;
        if (hasArtist && sa < 0.45) s *= 0.45;
        if (!wantVersion && VERSION_TAG.matcher(ct == null ? "" : ct).find()) s *= 0.6;
        return s;
    }

    private static double similar(String a, String b) {
        String x = norm(a), y = norm(b);
        if (x.length() == 0 || y.length() == 0) return 0;
        if (x.equals(y)) return 1.0;
        if (x.contains(y) || y.contains(x)) return 0.85;
        if (x.length() < 2 || y.length() < 2) return 0;
        Set<String> ga = new HashSet<>(), gb = new HashSet<>();
        for (int i = 0; i + 1 < x.length(); i++) ga.add(x.substring(i, i + 2));
        for (int i = 0; i + 1 < y.length(); i++) gb.add(y.substring(i, i + 2));
        if (ga.isEmpty() || gb.isEmpty()) return 0;
        int inter = 0;
        for (String g : ga) if (gb.contains(g)) inter++;
        return 2.0 * inter / (ga.size() + gb.size());
    }

    private static String norm(String s) {
        if (s == null) return "";
        String x = Chinese.toSimplified(s).toLowerCase();
        x = x.replaceAll("\\([^)]*\\)|（[^）]*）|\\[[^\\]]*\\]|【[^】]*】", " ");
        x = x.replaceAll("[\\s\\-_.,·、'\"’“”！!?？~&+/]", "");
        return x;
    }

    private static boolean containsCjk(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF)) return true;
        }
        return false;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }

    private static String shortMsg(Throwable e) {
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : m;
    }

    // ---------------------------------------------------------------- HTTP
    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(TIMEOUT);
        c.setReadTimeout(TIMEOUT);
        c.setRequestProperty("User-Agent", UA);
        c.setInstanceFollowRedirects(true);
        return c;
    }

    /** 重试 3 次：LRCLIB 经常回 503「server busy」，不带重试会漏掉大量结果 */
    private static String getText(String url) {
        for (int attempt = 0; attempt < 3; attempt++) {
            String s = getTextOnce(url);
            if (s != null) return s;
            if (attempt < 2) sleep(900L * (attempt + 1));
        }
        return null;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {}
    }

    private static String getTextOnce(String url) {
        HttpURLConnection c = null;
        try {
            c = open(url);
            int code = c.getResponseCode();
            if (code != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 4 * 1024 * 1024) break;
            }
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static byte[] getBytes(String url) {
        for (int attempt = 0; attempt < 3; attempt++) {
            byte[] b = getBytesOnce(url);
            if (b != null) return b;
            if (attempt < 2) sleep(900L * (attempt + 1));
        }
        return null;
    }

    private static byte[] getBytesOnce(String url) {
        HttpURLConnection c = null;
        try {
            c = open(url);
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 8 * 1024 * 1024) break;
            }
            in.close();
            return bo.toByteArray();
        } catch (Throwable e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
