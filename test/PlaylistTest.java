import com.minis.music.data.Playlist;

import java.util.ArrayList;
import java.util.Arrays;

/** 播放列表的纯逻辑测试（不碰 Android / 文件） */
public class PlaylistTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    public static void main(String[] a) {
        System.out.println("=== 基本属性 ===");
        Playlist p = new Playlist("我的最爱");
        check("名字", "我的最爱", p.name);
        check("有 id", true, p.id != null && p.id.length() > 0);
        check("初始为空", 0, p.size());
        check("isEmpty", true, p.isEmpty());
        check("创建时间 > 0", true, p.createdAt > 0);

        System.out.println("\n=== 添加 ===");
        int n = p.addAll(Arrays.asList("/m/a.flac", "/m/b.flac", "/m/c.flac"));
        check("加了 3 首", 3, n);
        check("size = 3", 3, p.size());
        check("顺序正确", "/m/a.flac", p.paths.get(0));
        check("顺序正确2", "/m/c.flac", p.paths.get(2));

        System.out.println("\n=== 去重 ===");
        n = p.addAll(Arrays.asList("/m/b.flac", "/m/d.flac"));
        check("只加进 1 首", 1, n);
        check("size = 4", 4, p.size());
        check("b 仍在原位", "/m/b.flac", p.paths.get(1));
        check("d 在最后", "/m/d.flac", p.paths.get(3));

        n = p.addAll(Arrays.asList("/m/a.flac", "/m/b.flac"));
        check("全重复时返回 0", 0, n);
        check("size 不变", 4, p.size());

        System.out.println("\n=== 空值与脏数据 ===");
        n = p.addAll(null);
        check("null 返回 0", 0, n);
        n = p.addAll(new ArrayList<String>());
        check("空列表返回 0", 0, n);
        n = p.addAll(Arrays.asList(null, "", "/m/e.flac"));
        check("过滤 null 和空串", 1, n);
        check("只加了 e", "/m/e.flac", p.paths.get(4));

        System.out.println("\n=== contains / remove ===");
        check("包含 b", true, p.contains("/m/b.flac"));
        check("不包含 z", false, p.contains("/m/z.flac"));
        check("null 不包含", false, p.contains(null));
        check("删除 b 成功", true, p.remove("/m/b.flac"));
        check("删除后 size = 4", 4, p.size());
        check("再删 b 失败", false, p.remove("/m/b.flac"));
        check("删不存在的失败", false, p.remove("/nope.flac"));

        System.out.println("\n=== updatedAt 会更新 ===");
        long before = p.updatedAt;
        try {
            Thread.sleep(5);
        } catch (Exception ignored) {}
        p.addAll(Arrays.asList("/m/f.flac"));
        check("有实际变更时 updatedAt 前进", true, p.updatedAt >= before);

        System.out.println("\n=== 两个列表互不影响 ===");
        Playlist p2 = new Playlist("通勤");
        p2.addAll(Arrays.asList("/m/x.flac"));
        check("p2 独立", 1, p2.size());
        check("p 不受影响", 5, p.size());
        check("id 不同", true, !p.id.equals(p2.id));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
