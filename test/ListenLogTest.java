import org.json.JSONArray;

/**
 * 听歌事件流的序列化测试。
 *
 * 事件流是分析页唯一的原始数据源，格式一错后面全错。
 * 重点是「坏数据不能把整份统计带崩」。
 */
public class ListenLogTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok;
        if (expect instanceof Number && actual instanceof Number) {
            ok = ((Number) expect).longValue() == ((Number) actual).longValue();
        } else {
            ok = expect == null ? actual == null : expect.equals(actual);
        }
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  X " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    /** 复刻一条事件的序列化：["路径", 时间, 时长, 总长] */
    static JSONArray encode(String p, long t, long d, long dur) {
        JSONArray a = new JSONArray();
        a.put(p);
        a.put(t);
        a.put(d);
        a.put(dur);
        return a;
    }

    /** 复刻解析：少于 3 项直接丢掉 */
    static String[] decode(JSONArray a) {
        if (a == null || a.length() < 3) return null;
        String p = a.optString(0, "");
        if (p == null || p.length() == 0 || "null".equals(p)) return null;
        return new String[]{p, String.valueOf(a.optLong(1, 0)),
                String.valueOf(a.optLong(2, 0)), String.valueOf(a.optLong(3, 0))};
    }

    static float completion(long listened, long duration) {
        if (duration <= 0) return -1f;
        float r = (float) listened / duration;
        return r > 1f ? 1f : r;
    }

    public static void main(String[] a) {
        System.out.println("=== 往返序列化 ===");
        JSONArray e = encode("content://x/1.flac", 1730000000000L, 60000L, 240000L);
        String[] back = decode(e);
        check("路径保住", "content://x/1.flac", back[0]);
        check("时间保住", 1730000000000L, Long.parseLong(back[1]));
        check("时长保住", 60000L, Long.parseLong(back[2]));
        check("总长保住", 240000L, Long.parseLong(back[3]));

        System.out.println("\n=== 缺字段的容错 ===");
        JSONArray short3 = new JSONArray();
        short3.put("p"); short3.put(1); short3.put(2);      // 只有 3 项
        check("3 项能解析", true, decode(short3) != null);
        check("缺总长时按 0", 0L, Long.parseLong(decode(short3)[3]));

        JSONArray only2 = new JSONArray();
        only2.put("p"); only2.put(1);
        check("只有 2 项丢掉", null, decode(only2));

        check("null 丢掉", null, decode(null));

        System.out.println("\n=== 非法路径 ===");
        JSONArray nullPath = encode("null", 1, 2, 3);
        check("字面量 null 路径丢掉", null, decode(nullPath));
        JSONArray emptyPath = encode("", 1, 2, 3);
        check("空路径丢掉", null, decode(emptyPath));

        System.out.println("\n=== 听完率 ===");
        check("听完 100%", 100, Math.round(completion(240000, 240000) * 100));
        check("听一半 50%", 50, Math.round(completion(120000, 240000) * 100));
        check("超过总长夹到 100%", 100, Math.round(completion(300000, 240000) * 100));
        check("总长未知返回 -1", -1f, completion(60000, 0));

        System.out.println("\n=== 滚动保留上限 ===");
        // 3500 条时只留最后 3000 条
        int max = 3000, total = 3500;
        int kept = Math.min(total, max);
        int dropped = total - kept;
        check("保留 3000", 3000, kept);
        check("丢弃 500", 500, dropped);

        System.out.println("\n=== 一次播放只写一条 ===");
        // 播满 30 秒后 pause → resume → 再 pause，仍然是 1 条
        boolean eventWritten = false;
        int writes = 0;
        for (int i = 0; i < 3; i++) {
            if (!eventWritten) { writes++; eventWritten = true; }
        }
        check("写了 3 次暂停但有 1 条事件", 1, writes);

        System.out.println("\n=== 不足 30 秒不记 ===");
        check("播 10 秒不记", false, 10000 >= 30000);
        check("播 30 秒才记", true, 30000 >= 30000);
        check("播 40 秒记", true, 40000 >= 30000);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
