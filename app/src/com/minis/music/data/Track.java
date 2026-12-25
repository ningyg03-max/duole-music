package com.minis.music.data;

/** 一首歌在索引里的全部信息。字段全部公开，序列化/比较都在 TrackIndex 里做。 */
public class Track {
    public String path = "";
    public String title = "";
    public String artist = "";
    public String album = "";
    public String albumArtist = "";
    public String genre = "";

    public long size;
    public long mtime;
    public int durationMs;
    public int trackNo;
    public int year;
    public boolean hasArt;
    /** 旁挂封面路径/URI（与歌曲同名的 jpg/png）；空表示用内嵌图 */
    public String artPath = "";
    /** 旁挂歌词的文件 URI（SAF 模式下是 content://，File 模式下是绝对路径） */
    public String lrcPath = "";
    /** 相对授权根目录的路径，用于展示与文件名解析 */
    public String relPath = "";

    /** 累计播放次数（播够一定时长才 +1，避免快速切歌刷数） */
    public int playCount = 0;
    /** 最后一次播放的时间戳（毫秒），0 表示从未播放 */
    public long lastPlayedAt = 0;

    /**
     * 响度均衡的建议增益（dB）。
     *
     * Float.MIN_VALUE = 还没分析过（用这个哨兵值而不是 0，
     * 因为 0 dB 是"分析过、不需要调整"的合法结果，两者必须能区分）。
     */
    public float gainDb = Float.MIN_VALUE;

    /** 是否已有增益数据 */
    public boolean hasGain() {
        return gainDb != Float.MIN_VALUE;
    }

    /** 实际要应用的增益；未分析或功能关闭时为 1.0 */
    public float gainLinear() {
        if (!hasGain() || gainDb == 0f) return 1f;
        return com.minis.music.play.PcmGain.toLinear(gainDb);
    }

    /** 是否听过的（用于搜索页空态的排序） */
    public boolean played() {
        return playCount > 0;
    }

    public boolean hasCover() {
        return hasArt || (artPath != null && artPath.length() > 0);
    }

    /** 文件名解析时留下的原始两段，用于全局统计判断谁是艺人 */
    public transient String rawLeft = "";
    public transient String rawRight = "";

    public String displayTitle() {
        return title == null || title.length() == 0 ? nameOnly() : title;
    }

    public String displayArtist() {
        return artist == null || artist.length() == 0 ? "未知艺人" : artist;
    }

    public String nameOnly() {
        // SAF 模式下 path 是 content://（含 %2F 转义），用 relPath 更可靠
        String src = (relPath != null && relPath.length() > 0) ? relPath : path;
        int i = src.lastIndexOf('/');
        String n = i >= 0 ? src.substring(i + 1) : src;
        int d = n.lastIndexOf('.');
        return d > 0 ? n.substring(0, d) : n;
    }

    /** 专辑归并用的 key：名 + 艺人，避免不同歌手的同名专辑被合并 */
    public String albumKey() {
        String a = album == null ? "" : album.trim();
        if (a.length() == 0) a = "未知专辑";
        String aa = albumArtist != null && albumArtist.length() > 0
                ? albumArtist : displayArtist();
        return a + "\u0001" + aa;
    }

    public String displayAlbum() {
        return album == null || album.trim().length() == 0 ? "未知专辑" : album.trim();
    }

    public static String formatDuration(int ms) {
        if (ms <= 0) return "--:--";
        int total = ms / 1000;
        int m = total / 60, s = total % 60;
        if (m >= 60) {
            int h = m / 60;
            return h + ":" + pad(m % 60) + ":" + pad(s);
        }
        return m + ":" + pad(s);
    }

    private static String pad(int v) {
        return v < 10 ? "0" + v : String.valueOf(v);
    }
}
