import com.minis.music.util.CoverMath;

/**
 * 封面清晰度相关的尺寸计算测试。
 *
 * 用户反馈「专辑页面不是很清晰」。查下来是三个问题：
 *   1. 解码用 RGB_565（16bit 色）→ 渐变出色带，看着发灰
 *   2. scale() 按**长边**缩 → 非正方形封面短边不够，被 CoverView 放大会糊
 *   3. 磁盘缓存 640 但网格要 479，中间多一次缩放
 *
 * 这里锁住第 2 条（最容易再写错的一条）。
 */
public class CoverSizeTest {

    static int pass = 0, fail = 0;

    static void check(String what, Object expect, Object actual) {
        boolean ok = expect == null ? actual == null : expect.equals(actual);
        if (ok) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + expect + "] 实际[" + actual + "]");
        }
    }

    static void checkSize(String what, int ew, int eh, int[] actual) {
        if (actual[0] == ew && actual[1] == eh) pass++;
        else {
            fail++;
            System.out.println("  ✗ " + what + "  期望[" + ew + "x" + eh
                    + "] 实际[" + actual[0] + "x" + actual[1] + "]");
        }
    }

    public static void main(String[] a) {
        System.out.println("=== 正方形封面 ===");
        checkSize("800×800 → 479", 479, 479, CoverMath.scaledSize(800, 800, 479));

        System.out.println("\n=== 非正方形：短边必须达到目标 ===");
        // 800×717 → 短边 717 缩到 479，长边 800 变成 534
        int[] r = CoverMath.scaledSize(800, 717, 479);
        checkSize("800×717 → 短边 479", 534, 479, r);
        check("短边正好是 479（不会被 CoverView 放大）", 479, r[1]);

        // 800×600 → 短边 600 → 479，长边 639
        checkSize("800×600 → 短边 479", 639, 479, CoverMath.scaledSize(800, 600, 479));

        // 竖图 717×800
        int[] portrait = CoverMath.scaledSize(717, 800, 479);
        checkSize("717×800 → 短边 479", 479, 534, portrait);
        check("竖图短边也是 479", 479, portrait[0]);

        System.out.println("\n=== 原图已够大就不放大 ===");
        checkSize("400×400 请求 479 → 保持 400",
                400, 400, CoverMath.scaledSize(400, 400, 479));
        checkSize("300×300 请求 900 → 保持 300",
                300, 300, CoverMath.scaledSize(300, 300, 900));

        System.out.println("\n=== 极端长条图有上限 ===");
        // 1000×200：短边 200 要放到 479 需要 2.4 倍，长边会到 2395 —— 太夸张。
        // 上限 px*2 = 958，所以长边压到 958，短边变成 192。
        int[] wide = CoverMath.scaledSize(1000, 200, 479);
        check("长边不超过 px*2", true, Math.max(wide[0], wide[1]) <= 479 * 2 + 1);
        check("长边压到 958", 958, Math.max(wide[0], wide[1]));
        System.out.printf("    1000×200 → %dx%d%n", wide[0], wide[1]);

        System.out.println("\n=== 边界 ===");
        checkSize("宽 0 不崩", 0, 100, CoverMath.scaledSize(0, 100, 479));
        checkSize("高 0 不崩", 100, 0, CoverMath.scaledSize(100, 0, 479));
        checkSize("px 0 不崩", 800, 800, CoverMath.scaledSize(800, 800, 0));
        // 无效输入原样返回（不崩、不产生怪尺寸）
        int[] neg = CoverMath.scaledSize(-1, -1, 479);
        check("负数原样返回不崩", true, neg[0] == -1 && neg[1] == -1);

        System.out.println("\n=== 网格场景：479 显示区 + 1.35 超采样 ===");
        int cellW = 479;
        int requestPx = Math.round(cellW * 1.35f);
        check("请求尺寸 = 647", 647, requestPx);
        // 800×717 的图按 647 请求，短边 647 > 479，缩下去更锐利
        int[] grid = CoverMath.scaledSize(800, 717, requestPx);
        System.out.printf("    800×717 请求 647 → %dx%d%n", grid[0], grid[1]);
        check("短边富余（> 显示尺寸）", true, grid[1] > cellW);
        check("短边 = 647", 647, grid[1]);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
