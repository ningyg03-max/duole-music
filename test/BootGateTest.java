/**
 * 「两个异步条件都就绪」的时序测试。
 *
 * 这是修复"歌名显示成路径"时抽出来的逻辑 ——
 * 曲库扫描完成和服务连接先后顺序不确定，之前靠"两边各写一句 if"糊过去，
 * 结果两边都可能跑在对方还没就绪时。
 */
public class BootGateTest {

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

    /** 复刻 BootGate */
    static class Gate {
        boolean lib, svc;
        Runnable action;
        int gen, firedInGen = -1;
        int runs = 0;

        void setAction(Runnable r) { action = r; fire(); }
        void libraryReady() { lib = true; fire(); }
        void serviceReady() { svc = true; fire(); }
        void resetService() { svc = false; gen++; }
        void resetLibrary() { lib = false; gen++; }
        boolean isReady() { return lib && svc; }

        void fire() {
            if (!lib || !svc || action == null) return;
            if (firedInGen == gen) return;
            firedInGen = gen;
            runs++;
            // 真实实现里是 try-catch 包住的：动作炸了不能影响闸门状态
            try {
                action.run();
            } catch (Throwable ignored) {
            }
        }
    }

    public static void main(String[] a) {
        System.out.println("=== 顺序一：扫描先完成，服务后连上 ===");
        Gate g = new Gate();
        g.setAction(new Runnable() { public void run() {} });
        g.libraryReady();
        check("只有曲库时不执行", 0, g.runs);
        g.serviceReady();
        check("服务连上后执行一次", 1, g.runs);

        System.out.println("\n=== 顺序二：服务先连上，扫描后完成 ===");
        Gate g2 = new Gate();
        g2.setAction(new Runnable() { public void run() {} });
        g2.serviceReady();
        check("只有服务时不执行", 0, g2.runs);
        g2.libraryReady();
        check("扫描完成后执行一次", 1, g2.runs);

        System.out.println("\n=== 重复触发不会重复执行 ===");
        g.libraryReady();
        g.serviceReady();
        g.serviceReady();
        check("仍是 1 次", 1, g.runs);

        System.out.println("\n=== 服务被杀后重连，要再跑一次 ===");
        g.resetService();
        check("重置后未就绪", false, g.isReady());
        g.serviceReady();
        check("重连后执行第 2 次", 2, g.runs);

        System.out.println("\n=== 重新扫描曲库也要再跑（元信息变了）===");
        g.resetLibrary();
        check("重置后未就绪", false, g.isReady());
        g.libraryReady();
        check("重扫后执行第 3 次", 3, g.runs);

        System.out.println("\n=== 动作设置得晚也能补跑 ===");
        Gate g3 = new Gate();
        g3.libraryReady();
        g3.serviceReady();
        check("没动作时不执行", 0, g3.runs);
        g3.setAction(new Runnable() { public void run() {} });
        check("设置后立刻补跑", 1, g3.runs);

        System.out.println("\n=== 动作抛异常不影响状态 ===");
        Gate g4 = new Gate();
        g4.setAction(new Runnable() {
            public void run() { throw new RuntimeException("故意炸"); }
        });
        boolean threw = false;
        try {
            g4.libraryReady();
            g4.serviceReady();
        } catch (RuntimeException e) {
            threw = true;
        }
        check("异常被吞掉，不外抛", false, threw);
        check("已标记执行过", 1, g4.runs);

        System.out.println("\n=== 正常路径：两个都就绪 ===");
        Gate g5 = new Gate();
        g5.setAction(new Runnable() { public void run() {} });
        g5.libraryReady();
        g5.serviceReady();
        check("isReady 为真", true, g5.isReady());

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
