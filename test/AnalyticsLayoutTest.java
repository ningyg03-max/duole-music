import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;

/**
 * 分析页"显示哪些区块"的守门测试。
 *
 * 用户明确要求移除四个区块（星期分布、常听艺人、常听专辑、年代偏好），
 * 理由是这些指标看完没什么可行动的。保留的是能指导行动的：
 * 时段热力图、总被切掉的歌、从没听过的歌、单曲循环。
 *
 * 这里直接读源码文件检查，防止以后谁又把它们加回来。
 */
public class AnalyticsLayoutTest {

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

    static String readAll(String path) throws Exception {
        StringBuilder sb = new StringBuilder();
        BufferedReader r = new BufferedReader(new FileReader(path));
        try {
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        } finally {
            r.close();
        }
        return sb.toString();
    }

    public static void main(String[] a) throws Exception {
        String src = readAll("app/src/com/minis/music/ui/AnalyticsPage.java");

        System.out.println("=== 必须存在的区块 ===");
        check("概览", true, src.contains("overview(a, body, r)"));
        check("时段热力图", true, src.contains("hourHeatmap(a, body, r)"));
        check("总被切掉", true, src.contains("skippedSection(a, body, r)"));
        check("从没听过", true, src.contains("neverPlayedSection(a, body, r, host)"));
        check("单曲循环", true, src.contains("repeatSection(a, body, r, host)"));

        System.out.println("\n=== 必须已移除的区块 ===");
        check("星期分布不渲染", false, src.contains("weekdayBars(a, body, r)"));
        check("常听艺人不渲染", false, src.contains("\"常听艺人\""));
        check("常听专辑不渲染", false, src.contains("\"常听专辑\""));
        check("年代偏好不渲染", false, src.contains("\"年代偏好\""));
        check("weekdayBars 方法已删", false, src.contains("private static void weekdayBars"));
        check("rankSection 方法已删", false, src.contains("private static void rankSection"));
        check("weekdayName 方法已删", false, src.contains("static String weekdayName"));

        System.out.println("\n=== 概览不再提「周几听得最多」===");
        check("不再用 peakWeekday 做文案", false, src.contains("peakWeekday"));

        System.out.println("\n=== 渲染顺序：先概览，最后是三个行动项 ===");
        int pOverview = src.indexOf("overview(a, body, r)");
        int pHeat = src.indexOf("hourHeatmap(a, body, r)");
        int pSkip = src.indexOf("skippedSection(a, body, r)");
        check("概览在热力图前", true, pOverview < pHeat);
        check("热力图在总被切掉前", true, pHeat < pSkip);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
