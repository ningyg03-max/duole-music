package com.minis.music.data;

import android.media.MediaMetadataRetriever;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 元信息读取：优先标签，读不到再用文件名。
 * 用户的曲库 10/11 个文件没有标签，所以文件名解析必须够聪明。
 */
public final class MetaReader {

    private static final Pattern LEADING_NUM =
            Pattern.compile("^\\s*(\\d{1,3})\\s*[-._)\\]]?\\s+");
    private static final Pattern TRAILING_BRACKET =
            Pattern.compile("\\s*[\\[\\(【]([^\\]\\)】]{1,40})[\\]\\)】]\\s*$");
    private static final Pattern AUDIO_EXT = Pattern.compile(
            "(?i)\\.(mp3|flac|m4a|mp4|ogg|oga|opus|wav|ape|wv|aiff|aac|wma)$");

    private MetaReader() {}

    /** 用 MediaMetadataRetriever 读标签；任何异常都吞掉，返回 null 表示完全无标签。 */
    public static void readTags(Track t) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(t.path);
            t.title = nz(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE));
            t.artist = nz(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST));
            if (t.artist.length() == 0) {
                t.artist = nz(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST));
            }
            t.album = nz(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM));
            t.albumArtist = nz(r.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST));
            t.genre = nz(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE));

            String dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (dur != null) {
                try { t.durationMs = Integer.parseInt(dur); } catch (Exception ignored) {}
            }
            String yr = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR);
            if (yr != null) {
                try { t.year = Integer.parseInt(yr.replaceAll("[^0-9]", "")); }
                catch (Exception ignored) {}
            }
            String cd = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER);
            if (cd != null) {
                try {
                    t.trackNo = Integer.parseInt(cd.replaceAll("[^0-9].*$", ""));
                } catch (Exception ignored) {}
            }
            t.hasArt = r.getEmbeddedPicture() != null;
        } catch (Exception e) {
            // 文件损坏 / 格式不支持 —— 保留已填的字段，继续走文件名回退
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
    }

    /**
     * SAF 版读标签：MediaMetadataRetriever 支持 content:// URI，
     * 但必须传 Context（否则它不知道怎么解析 content provider）。
     */
    public static void readTagsSaf(android.content.Context ctx, Track t) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(ctx, android.net.Uri.parse(t.path));
            t.title = nz(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE));
            t.artist = nz(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST));
            if (t.artist.length() == 0) {
                t.artist = nz(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST));
            }
            t.album = nz(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM));
            t.albumArtist = nz(r.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST));
            t.genre = nz(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE));

            String dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (dur != null) {
                try { t.durationMs = Integer.parseInt(dur); } catch (Exception ignored) {}
            }
            String yr = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR);
            if (yr != null) {
                try { t.year = Integer.parseInt(yr.replaceAll("[^0-9]", "")); }
                catch (Exception ignored) {}
            }
            String cd = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER);
            if (cd != null) {
                try { t.trackNo = Integer.parseInt(cd.replaceAll("[^0-9].*$", "")); }
                catch (Exception ignored) {}
            }
            t.hasArt = r.getEmbeddedPicture() != null;
        } catch (Exception e) {
            // 读不到标签就走文件名解析
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
    }

    /**
     * 从文件名拆出 (左段, 右段, 括号内容)。
     * "吴哥窟 - 吴雨霏[我本人]" → ("吴哥窟", "吴雨霏", "我本人")
     * 无法判断谁歌名谁艺人，交给 Scanner 用全库词频投票决定。
     */

    /**
     * 把 URL 编码的路径解成人能看的样子。
     *
     * SAF 返回的 content:// 路径长这样：
     *   content://.../tree/primary%3AMusic/document/primary%3AMusic%2F%E7%88%B1...mp3
     * 直接取最后一段会得到 "primary%3AMusic%2F%E7%88%B1..." 这种垃圾，
     * 之前"上次播放"恢复出来的标题就是这样（用户看到一串 %3A %2F）。
     */
    public static String decodePath(String path) {
        if (path == null) return "";
        if (path.indexOf('%') < 0) return path;
        StringBuilder out = new StringBuilder(path.length());
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        int i = 0;
        while (i < path.length()) {
            char c = path.charAt(i);
            if (c == '%' && i + 2 < path.length()) {
                int hi = hex(path.charAt(i + 1)), lo = hex(path.charAt(i + 2));
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi << 4) | lo);
                    i += 3;
                    continue;
                }
            }
            // 遇到非转义字符：先把攒下的字节按 UTF-8 还原
            if (bytes.size() > 0) {
                out.append(new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
                bytes.reset();
            }
            out.append(c);
            i++;
        }
        if (bytes.size() > 0) {
            out.append(new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
        }
        return out.toString();
    }

    private static int hex(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    public static String[] parseName(String path) {
        // ★ 先解码：content:// 路径是 URL 编码的，不解码会把
        //   "primary%3AMusic%2F..." 当成歌名显示出来
        path = decodePath(path == null ? "" : path);
        int i = path.lastIndexOf('/');
        String base = i >= 0 ? path.substring(i + 1) : path;
        base = AUDIO_EXT.matcher(base).replaceAll("");

        String album = "";
        Matcher mb = TRAILING_BRACKET.matcher(base);
        if (mb.find()) {
            album = mb.group(1).trim();
            base = base.substring(0, mb.start()).trim();
        }

        int trackNo = 0;
        Matcher mn = LEADING_NUM.matcher(base);
        if (mn.find()) {
            try { trackNo = Integer.parseInt(mn.group(1)); } catch (Exception ignored) {}
            base = base.substring(mn.end()).trim();
        }

        String[] out = new String[]{base, "", album, String.valueOf(trackNo)};
        int sep = indexOfSeparator(base);
        if (sep > 0) {
            String left = base.substring(0, sep).trim();
            int sepLen = sepLen(base, sep);
            String right = base.substring(sep + sepLen).trim();
            if (left.length() > 0 && right.length() > 0) {
                out[0] = left;
                out[1] = right;
            }
        }
        return out;
    }

    private static int indexOfSeparator(String s) {
        // 优先带空格的 " - "：否则 "A-Lin - 给我一个理由忘记" 会被 A-Lin 里的连字符拆开
        for (String sep : new String[]{" - ", " – ", " — "}) {
            int at = s.indexOf(sep);
            if (at > 0) return at;
        }
        int at = s.indexOf('-');
        if (at <= 0) at = s.indexOf('–');
        return at > 0 ? at : -1;
    }

    private static int sepLen(String s, int at) {
        for (String sep : new String[]{" - ", " – ", " — "}) {
            if (s.startsWith(sep, at)) return sep.length();
        }
        return 1;
    }

    /**
     * 找旁挂封面。优先级：
     *   1. 与歌曲同名的图（晴天.flac → 晴天.jpg）
     *   2. 目录里的 cover / folder / album / front / 封面
     * 找到就返回路径，没有返回空串。
     */
    public static String findSidecarArt(String audioPath) {
        int dot = audioPath.lastIndexOf('.');
        String base = dot > 0 ? audioPath.substring(0, dot) : audioPath;
        for (String ext : new String[]{".jpg", ".jpeg", ".png", ".webp"}) {
            java.io.File f = new java.io.File(base + ext);
            if (f.isFile() && f.length() > 1024) return f.getAbsolutePath();
            java.io.File fu = new java.io.File(base + ext.toUpperCase());
            if (fu.isFile() && fu.length() > 1024) return fu.getAbsolutePath();
        }
        int slash = audioPath.lastIndexOf('/');
        if (slash > 0) {
            String dir = audioPath.substring(0, slash);
            for (String name : new String[]{"cover", "folder", "album", "front",
                    "Cover", "Folder", "Album", "封面"}) {
                for (String ext : new String[]{".jpg", ".jpeg", ".png", ".webp"}) {
                    java.io.File f = new java.io.File(dir + "/" + name + ext);
                    if (f.isFile() && f.length() > 1024) return f.getAbsolutePath();
                }
            }
        }
        return "";
    }

    private static String nz(String s) {
        return s == null ? "" : s.trim();
    }

    /** 判断这段文字像不像艺人名（用于无标签且文件名有歧义时兜底） */
    public static boolean looksLikeArtist(String s) {
        if (s == null || s.length() == 0) return false;
        if (s.length() > 20) return false;
        // 含数字开头的多是歌名
        return !Character.isDigit(s.charAt(0));
    }
}
