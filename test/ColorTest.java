import com.minis.music.util.Blur;
import com.minis.music.util.ColorPicker;

/** 主色提取与模糊的算法测试（纯 int[] 运算，不碰 Bitmap） */
public class ColorTest {

    static int pass = 0, fail = 0;

    static void check(String what, boolean ok) {
        if (ok) pass++;
        else { fail++; System.out.println("  ✗ " + what); }
    }

    static int rgb(int r, int g, int b) {
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    static int[] fill(int w, int h, int color) {
        int[] p = new int[w * h];
        java.util.Arrays.fill(p, color);
        return p;
    }

    static float[] hsv(int c) {
        return ColorPicker.toHsv((c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF);
    }

    static int red(int c) { return (c >> 16) & 0xFF; }

    static void printHsv(String label, int c) {
        float[] h = hsv(c);
        System.out.printf("  %-22s #%06X  H=%5.1f S=%.2f V=%.2f%n",
                label, c & 0xFFFFFF, h[0], h[1], h[2]);
    }

    public static void main(String[] a) {
        System.out.println("=== 单色封面应当取到该色相 ===");
        int[] red = fill(48, 48, rgb(220, 40, 50));
        int d = ColorPicker.dominantOf(red, red.length);
        printHsv("纯红", d);
        float[] hsv = hsv(d);
        check("红色的色相应在 0±15 或 345~360", hsv[0] <= 15f || hsv[0] >= 345f);
        check("红色调色后明度落在 0.30~0.62", hsv[2] >= 0.29f && hsv[2] <= 0.63f);
        check("红色调色后饱和度 >= 0.30", hsv[1] >= 0.29f);

        int[] blue = fill(48, 48, rgb(40, 90, 210));
        int db = ColorPicker.dominantOf(blue, blue.length);
        printHsv("纯蓝", db);
        hsv = hsv(db);
        check("蓝色的色相在 200~240", hsv[0] >= 200f && hsv[0] <= 240f);

        int[] green = fill(48, 48, rgb(40, 180, 90));
        int dg = ColorPicker.dominantOf(green, green.length);
        printHsv("纯绿", dg);
        hsv = hsv(dg);
        check("绿色的色相在 90~160", hsv[0] >= 90f && hsv[0] <= 160f);

        System.out.println("\n=== 主色块 + 大面积暗边：应抓主色而不是暗部 ===");
        int[] mixed = new int[48 * 48];
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                boolean center = x > 12 && x < 36 && y > 12 && y < 36;
                mixed[y * 48 + x] = center ? rgb(30, 160, 230) : rgb(8, 8, 10);
            }
        }
        int dm = ColorPicker.dominantOf(mixed, mixed.length);
        printHsv("蓝天+暗边", dm);
        hsv = hsv(dm);
        check("宽高比 4:1 的主色块应压过暗边", hsv[0] >= 190f && hsv[0] <= 220f);

        System.out.println("\n=== 纯灰封面：不能返回纯黑 ===");
        int[] gray = fill(48, 48, rgb(128, 128, 128));
        int dgray = ColorPicker.dominantOf(gray, gray.length);
        printHsv("纯灰", dgray);
        check("灰图返回值不透明", (dgray >>> 24) == 0xFF);
        check("灰图明度不至于全黑", red(dgray) > 20);
        // 灰阶封面不该被"造"出一个色相（早期版本会返回偏红的 #805A5A）
        float[] g3 = hsv(dgray);
        check("灰图饱和度保持中性(<0.12)", g3[1] < 0.12f);
        int gr = red(dgray), gg = (dgray >> 8) & 0xFF, gb = dgray & 0xFF;
        check("灰图三通道接近相等", Math.max(gr, Math.max(gg, gb))
                - Math.min(gr, Math.min(gg, gb)) <= 12);

        System.out.println("\n=== 极端输入不崩 ===");
        check("null", ColorPicker.dominantOf(null, 0) == ColorPicker.DEFAULT);
        check("空数组", ColorPicker.dominantOf(new int[0], 0) == ColorPicker.DEFAULT);
        check("全黑图不崩", (ColorPicker.dominantOf(fill(8, 8, 0xFF000000), 64) >>> 24) == 0xFF);

        System.out.println("\n=== 模糊 ===");
        int[] solid = fill(40, 40, rgb(100, 150, 200));
        Blur.blurPixels(solid, 40, 40);
        boolean same = true;
        for (int c : solid) if (c != rgb(100, 150, 200)) { same = false; break; }
        check("纯色图模糊后仍是原色", same);

        // 左黑右白，模糊后中间应出现灰
        int[] edge = new int[40 * 40];
        for (int y = 0; y < 40; y++) {
            for (int x = 0; x < 40; x++) {
                edge[y * 40 + x] = x < 20 ? 0xFF000000 : 0xFFFFFFFF;
            }
        }
        Blur.blurPixels(edge, 40, 40);
        int mid = edge[20 * 40 + 20];
        int midR = red(mid);
        check("黑白边界模糊后出现中间灰", midR > 20 && midR < 235);

        int left = red(edge[20 * 40 + 0]);
        int right = red(edge[20 * 40 + 39]);
        check("左侧仍偏黑", left < 120);
        check("右侧仍偏白", right > 135);

        // 尺寸不外扩、不崩
        int[] odd = fill(7, 3, rgb(10, 200, 10));
        Blur.blurPixels(odd, 7, 3);
        check("非常规尺寸不崩", odd.length == 21);
        int[] bad = new int[4];
        Blur.blurPixels(bad, 100, 100);
        check("参数越界时安全返回", bad.length == 4);

        System.out.println("\n=== darken / withAlpha ===");
        int base = rgb(200, 100, 50);
        int dk = ColorPicker.darken(base, 0.5f);
        check("darken 后更暗", red(dk) < 200);
        check("darken 保持色相大致不变",
                Math.abs((dk & 0xFF) - 25) < 40);
        check("withAlpha 只改 alpha",
                (ColorPicker.withAlpha(base, 0x80) >>> 24) == 0x80
                        && (ColorPicker.withAlpha(base, 0x80) & 0xFFFFFF) == (base & 0xFFFFFF));

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
