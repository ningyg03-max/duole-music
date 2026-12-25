package com.minis.music.data;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 判定文件名里「哪一半是歌名、哪一半是艺人」。
 *
 * 单看一个文件无法判断，因为两种写法都存在：
 *   中文下载站惯用  歌名 - 歌手     （吴哥窟 - 吴雨霏）
 *   英文/iTunes 惯用 Artist - Title （Taylor Swift - Blank Space）
 *
 * 四个证据叠加打分：
 *   1. 标签证据：某个名字在别的歌的 tag 里当过 artist（最强，权重 3）
 *   2. 全库词频：艺人在多个文件里重复出现，歌名基本不重复（最多 2.1）
 *   3. 文字系统先验：中日韩对中日韩 → 右边当艺人；拉丁对拉丁 → 左边当艺人；混合 → 拉丁那侧当艺人（1）
 *   4. 全库侧别偏好：整个库都用「歌手 - 歌名」时，孤例也跟着走（最多 1.2）
 */
public final class NameResolver {

    private static final Pattern CJK = Pattern.compile(
            "[\\u3040-\\u30ff\\u3400-\\u4dbf\\u4e00-\\u9fff\\uac00-\\ud7af]");

    private NameResolver() {}

    public static boolean hasCjk(String s) {
        return s != null && CJK.matcher(s).find();
    }

    /** 左侧得分 - 右侧得分；> 0 表示左边是艺人 */
    public static double score(String left, String right,
                              Map<String, Integer> freq,
                              Set<String> taggedArtists,
                              double bias) {
        double l = 0, r = 0;

        // 1. 标签证据
        if (taggedArtists != null) {
            if (taggedArtists.contains(left)) l += 3;
            if (taggedArtists.contains(right)) r += 3;
        }

        // 2. 全库词频
        l += freqScore(freq == null ? null : freq.get(left));
        r += freqScore(freq == null ? null : freq.get(right));

        // 3. 文字系统先验
        boolean lc = hasCjk(left), rc = hasCjk(right);
        if (lc && rc) {
            r += 1;
            // 4. 侧别偏好只在这种「两条约定互相冲突」的情况下生效。
            //    拉丁对拉丁（Artist - Title）和中外混合（拉丁那侧是艺人）几乎是通用规律，
            //    不该被整个库的偏好推翻，否则一个中文库里夹两首英文歌就会判反。
            l += Math.max(0, bias);
            r += Math.max(0, -bias);
        } else if (!lc && !rc) {
            l += 1;
        } else if (!lc) {
            l += 1;
        } else {
            r += 1;
        }

        return l - r;
    }

    /**
     * 去掉「文字系统先验」和「侧别偏好」，只算硬证据（标签 + 词频）。
     * 用来判断这一行是否值得作为侧别投票的依据：
     * 只靠「中文对中文就把右边当艺人」的想当然判断，正是最容易错的那类，不能参与投票。
     */
    public static double evidence(String left, String right,
                                  Map<String, Integer> freq,
                                  Set<String> taggedArtists) {
        double l = 0, r = 0;
        if (taggedArtists != null) {
            if (taggedArtists.contains(left)) l += 3;
            if (taggedArtists.contains(right)) r += 3;
        }
        l += freqScore(freq == null ? null : freq.get(left));
        r += freqScore(freq == null ? null : freq.get(right));
        return l - r;
    }

    /** 是否值得作为侧别投票依据：硬证据必须足够强 */
    public static boolean confident(String left, String right,
                                    Map<String, Integer> freq,
                                    Set<String> taggedArtists) {
        return Math.abs(evidence(left, right, freq, taggedArtists)) >= 0.7;
    }

    public static boolean leftIsArtist(String left, String right,
                                       Map<String, Integer> freq,
                                       Set<String> taggedArtists,
                                       double bias) {
        return score(left, right, freq, taggedArtists, bias) > 0;
    }

    private static double freqScore(Integer n) {
        if (n == null || n <= 1) return 0;
        return Math.min(2.1, n * 0.7);    // 出现 2 次 → 1.4，3 次及以上封顶 2.1
    }
}
