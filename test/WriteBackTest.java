import com.minis.music.data.SafWriter;

/**
 * 写入后「回填索引字段」的契约测试。
 *
 * 踩过的坑：歌词写进文件了、弹窗也提示"已保存"，但播放页什么都不显示 ——
 * 因为播放页读的是 Track.lrcPath，而写完后没回填它，值还是空。
 *
 * 这里把「写入结果 → Track 字段」的映射规则固定下来：
 * 只有 ok 且 uri 非空才回填，失败时绝不能用空串覆盖已有的值。
 */
public class WriteBackTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    /** 复刻 MainActivity 里的回填逻辑 */
    static String applyWriteBack(String current, SafWriter.Result r) {
        if (r != null && r.ok && r.uri != null && r.uri.length() > 0) {
            return r.uri;
        }
        return current;      // 失败时保留原值，不能被空串覆盖
    }

    static SafWriter.Result r(boolean ok, String uri) {
        SafWriter.Result x = new SafWriter.Result();
        x.ok = ok;
        x.uri = uri;
        return x;
    }

    public static void main(String[] a) {
        System.out.println("=== 写入成功 → 回填 ===");
        check("空值被填上",
                "content://new.lrc", applyWriteBack("", r(true, "content://new.lrc")));
        check("旧值被覆盖",
                "content://new.lrc",
                applyWriteBack("content://old.lrc", r(true, "content://new.lrc")));

        System.out.println("\n=== 写入失败 → 保留原值 ===");
        check("失败不覆盖已有值",
                "content://old.lrc", applyWriteBack("content://old.lrc", r(false, "")));
        check("失败且原本为空，仍为空",
                "", applyWriteBack("", r(false, "")));
        check("ok 但 uri 为空也不覆盖",
                "content://old.lrc", applyWriteBack("content://old.lrc", r(true, "")));
        check("ok 但 uri 为 null 也不覆盖",
                "content://old.lrc", applyWriteBack("content://old.lrc", r(true, null)));
        check("null Result 安全",
                "content://old.lrc", applyWriteBack("content://old.lrc", null));

        System.out.println("\n=== 这正是「提示成功但不显示」的成因 ===");
        // 旧代码：写入成功但没回填 → lrcPath 仍是 ""
        String oldBehavior = "";   // 写完没赋值的 lrcPath
        check("旧行为导致歌词读不到", "", oldBehavior);
        // 新代码：回填后才有值
        String newBehavior = applyWriteBack("", r(true, "content://x.lrc"));
        check("新行为可以读到", true, newBehavior.length() > 0);

        System.out.println("\n=== 批量补全的计数规则 ===");
        // 规则：只有「写入真的成功」才计入 fixed，否则计入 writeFailed。
        // 之前无条件 changed=true，导致写失败也显示"成功补全 N 首"。
        int fixed = 0, writeFailed = 0;
        SafWriter.Result okR = r(true, "content://x.lrc");
        SafWriter.Result failR = r(false, "");
        for (SafWriter.Result x : new SafWriter.Result[]{okR, failR, okR}) {
            if (x.ok && x.uri.length() > 0) fixed++;
            else writeFailed++;
        }
        check("成功计数", 2, fixed);
        check("失败计数", 1, writeFailed);
        check("两者之和 = 总数", 3, fixed + writeFailed);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
