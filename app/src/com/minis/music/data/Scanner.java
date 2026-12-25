package com.minis.music.data;

import android.content.Context;
import android.net.Uri;

import com.minis.music.util.SafFs;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 扫描器。两种模式：
 *
 *   SAF 模式（默认）：用户授权一个文件夹，用 ContentResolver 遍历。
 *     不需要任何存储权限，也就不会有「所有文件访问权限」引发的安全提醒。
 *
 *   File 模式（回落）：用户没授权时，仍可用 MediaStore/File 扫 Music 目录，
 *     但读不到 .lrc —— 作为"至少能听歌"的兜底。
 */
public final class Scanner {

    private static final Set<String> AUDIO_EXT = new HashSet<>();
    static {
        Collections.addAll(AUDIO_EXT, "mp3", "flac", "m4a", "mp4", "ogg", "oga",
                "opus", "wav", "ape", "wv", "aiff", "aac", "wma");
    }

    public interface Callback {
        void onProgress(int done, int total, String current);

        void onDone(List<Track> tracks, int reused, int parsed);
    }

    private Scanner() {}

    private static boolean isAudio(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0) return false;
        return AUDIO_EXT.contains(name.substring(dot + 1).toLowerCase(Locale.US));
    }

    /** SAF 扫描（主力路径） */
    public static void scanSaf(Context ctx, Callback cb) {
        Uri tree = SafStore.treeUri(ctx);
        if (tree == null) {
            cb.onDone(new ArrayList<Track>(), 0, 0);
            return;
        }

        Map<String, Track> cache = TrackIndex.load(ctx);
        String rootId = android.provider.DocumentsContract.getTreeDocumentId(tree);

        List<SafFs.Entry> entries = new ArrayList<>();
        cb.onProgress(0, 0, "正在列出文件夹…");
        SafFs.listTree(ctx, tree, rootId, "", entries, 0);

        List<SafFs.Entry> audio = new ArrayList<>();
        for (SafFs.Entry e : entries) {
            if (isAudio(e.name) && e.size > 4096) audio.add(e);
        }

        int total = audio.size();
        List<Track> out = new ArrayList<>(total);
        Map<String, Track> fresh = new HashMap<>();
        List<Track> needName = new ArrayList<>();
        Set<String> taggedArtists = new HashSet<>();
        int reused = 0, parsed = 0;

        for (int i = 0; i < total; i++) {
            SafFs.Entry e = audio.get(i);
            if ((i & 7) == 0) cb.onProgress(i, total, e.name);

            // 缓存 key 用 uri（SAF 下 uri 稳定；relPath 可能因改名而变）
            Track cached = cache.get(e.uri);
            if (cached != null && cached.mtime == e.mtime && cached.size == e.size) {
                // relPath 可能因为目录改名而变，每次都刷新一下
                cached.relPath = e.relPath;
                out.add(cached);
                fresh.put(cached.path, cached);
                if (cached.artist.length() > 0) taggedArtists.add(cached.artist);
                reused++;
                continue;
            }

            Track t = new Track();
            t.path = e.uri;                  // ★ path 现在是 content:// uri
            t.relPath = e.relPath;
            t.mtime = e.mtime;
            t.size = e.size;

            MetaReader.readTagsSaf(ctx, t);

            if (t.artist.length() > 0) taggedArtists.add(t.artist);
            if (t.title.length() == 0 || t.artist.length() == 0) {
                String[] nm = MetaReader.parseName(e.relPath);
                t.rawLeft = nm[0];
                t.rawRight = nm[1];
                if (t.album.length() == 0 && nm[2].length() > 0) t.album = nm[2];
                if (t.trackNo == 0) {
                    try { t.trackNo = Integer.parseInt(nm[3]); } catch (Exception ignored) {}
                }
                needName.add(t);
            }
            parsed++;
            out.add(t);
            fresh.put(t.path, t);
        }

        resolveNames(needName, taggedArtists);
        findSidecars(out, entries);

        // 诊断：有多少首配到了歌词 / 封面
        int withLrc = 0, withArt = 0;
        for (Track t : out) {
            if (t.lrcPath != null && t.lrcPath.length() > 0) withLrc++;
            if (t.artPath != null && t.artPath.length() > 0) withArt++;
        }
        com.minis.music.util.CrashLog.log("Scan", total + " 首 · 配到歌词 " + withLrc
                + " · 配到封面 " + withArt);
        if (total > 0 && withLrc == 0) {
            // 一首都没配上，把第一个文件的配对细节打出来便于排查
            Track t0 = out.get(0);
            com.minis.music.util.CrashLog.log("Scan", "例: relPath=" + t0.relPath
                    + " docId=" + stripTree(t0.path)
                    + " parent=" + SafFs.parentOf(stripTree(t0.path)));
        }

        sort(out);
        TrackIndex.save(ctx, out);
        cb.onProgress(total, total, "");
        cb.onDone(out, reused, parsed);
    }

    /**
     * 给每首歌找同名 .lrc 和 .jpg。
     *
     * ★ 用扫描时已经拿到的 entries 建一张「相对路径 → uri」索引，再去配对。
     *   之前是每个目录再发一次 ContentResolver 查询（靠 docId 拼父目录），
     *   既慢又依赖 provider 的 docId 格式 —— 换个文件管理器就可能全查不到。
     *   现在只依赖遍历时自己拼的 relPath，与 provider 无关。
     */
    private static void findSidecars(List<Track> tracks, List<SafFs.Entry> allEntries) {
        Map<String, String> byRel = new HashMap<>();
        for (SafFs.Entry e : allEntries) {
            if (e.relPath == null || e.relPath.length() == 0) continue;
            String lower = e.relPath.toLowerCase(Locale.US);
            // 跳过明显无效的歌词文件：历史遗留的 4 个 .lrc 内容只有 "null"
            // （4 字节）。不跳过的话会被当成"有歌词"，再也不会去补。
            if (lower.endsWith(".lrc") || lower.endsWith(".lrc.txt")) {
                if (e.size > 0 && e.size < 8) continue;
            }
            byRel.put(lower, e.uri);
        }
        int withLrc = 0, withArt = 0;
        for (Track t : tracks) {
            String base = stripExt(t.relPath);
            if (base == null || base.length() == 0) continue;
            String lrc = byRel.get((base + ".lrc").toLowerCase(Locale.US));
            if (lrc == null) {
                // 兼容历史遗留：旧的写入用了 text/plain MIME，
                // 部分文件管理器会补成 ".lrc.txt"。这些文件里多数是正常歌词，
                // 不能因为后缀多了一段就当成"没有歌词"。
                lrc = byRel.get((base + ".lrc.txt").toLowerCase(Locale.US));
            }
            if (lrc != null) {
                t.lrcPath = lrc;
                withLrc++;
            } else {
                t.lrcPath = "";
            }
            String art = byRel.get((base + ".jpg").toLowerCase(Locale.US));
            if (art == null) art = byRel.get((base + ".jpeg").toLowerCase(Locale.US));
            if (art == null) art = byRel.get((base + ".png").toLowerCase(Locale.US));
            if (art == null) art = byRel.get((base + ".webp").toLowerCase(Locale.US));
            if (art != null) {
                t.artPath = art;
                withArt++;
            }
        }
        com.minis.music.util.CrashLog.log("Scan", "配对结果：歌词 " + withLrc
                + " · 封面(旁挂) " + withArt + " / 共 " + tracks.size());
    }

    /** 去掉扩展名，保留目录部分（"a/b/c.flac" → "a/b/c"） */
    private static String stripExt(String relPath) {
        if (relPath == null) return null;
        int dot = relPath.lastIndexOf('.');
        int slash = relPath.lastIndexOf('/');
        if (dot > slash && dot > 0) return relPath.substring(0, dot);
        return relPath;
    }

    private static String stripTree(String uri) {
        try {
            Uri u = Uri.parse(uri);
            String id = android.provider.DocumentsContract.getDocumentId(u);
            return id;
        } catch (Throwable e) {
            return null;
        }
    }


    /** 全库词频投票，决定文件名里谁歌名谁艺人 */
    static void resolveNames(List<Track> needName, Set<String> taggedArtists) {
        Map<String, Integer> freq = new HashMap<>();
        for (Track t : needName) {
            if (t.rawLeft.length() > 0) bump(freq, t.rawLeft);
            if (t.rawRight.length() > 0) bump(freq, t.rawRight);
        }

        int leftVotes = 0, rightVotes = 0;
        for (Track t : needName) {
            if (t.rawRight.length() == 0) continue;
            if (!NameResolver.confident(t.rawLeft, t.rawRight, freq, taggedArtists)) continue;
            if (NameResolver.leftIsArtist(t.rawLeft, t.rawRight, freq, taggedArtists, 0)) {
                leftVotes++;
            } else {
                rightVotes++;
            }
        }
        double bias = 0;
        if (leftVotes + rightVotes >= 2) {
            bias = 1.2 * (leftVotes - rightVotes) / (double) (leftVotes + rightVotes);
        }

        for (Track t : needName) {
            String left = t.rawLeft, right = t.rawRight;
            if (right.length() == 0) {
                if (t.title.length() == 0) t.title = left;
                continue;
            }
            boolean leftIsArtist = NameResolver.leftIsArtist(left, right, freq,
                    taggedArtists, bias);
            String title = leftIsArtist ? right : left;
            String artist = leftIsArtist ? left : right;

            if (t.title.length() == 0) t.title = title;
            if (t.artist.length() == 0) t.artist = artist;
            if (t.albumArtist.length() == 0) t.albumArtist = t.artist;
        }
    }

    private static void bump(Map<String, Integer> m, String k) {
        Integer v = m.get(k);
        m.put(k, v == null ? 1 : v + 1);
    }

    public static void sort(List<Track> list) {
        final Collator coll = Collator.getInstance(Locale.CHINA);
        Collections.sort(list, new Comparator<Track>() {
            @Override
            public int compare(Track a, Track b) {
                int c = coll.compare(a.displayTitle(), b.displayTitle());
                if (c != 0) return c;
                return coll.compare(a.displayArtist(), b.displayArtist());
            }
        });
    }
}
