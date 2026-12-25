import com.minis.music.data.Playlist;
import com.minis.music.data.PlaylistStore;

/**
 * 「我喜欢」收藏功能测试。
 *
 * 内置列表要满足：不能被删除/改名、收藏状态可切换、重复收藏不重复添加。
 * PlaylistStore 里只有 byId/create/rename/delete 纯逻辑，
 * 不碰 Android，可以直接在 JVM 跑。
 */
public class FavoriteTest {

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
        System.out.println("=== 内置「我喜欢」列表 ===");
        check("固定 ID", "favorites", PlaylistStore.FAVORITES_ID);
        check("固定名称", "我喜欢", PlaylistStore.FAVORITES_NAME);

        PlaylistStore store = new PlaylistStore();
        Playlist fav = store.favorites();
        check("favorites() 创建出列表", true, fav != null);
        check("名字正确", "我喜欢", fav.name);
        check("ID 正确", "favorites", fav.id);
        check("再次获取是同一个", true, store.favorites() == fav);
        check("列表里只有一个", 1, store.all().size());

        System.out.println("\n=== 收藏 / 取消 ===");
        check("初始未收藏", false, store.isFavorite("/m/a.flac"));
        check("收藏返回 true", true, store.toggleFavorite("/m/a.flac"));
        check("现在已收藏", true, store.isFavorite("/m/a.flac"));
        check("列表里有 1 首", 1, store.favorites().size());
        check("取消收藏返回 false", false, store.toggleFavorite("/m/a.flac"));
        check("现在未收藏", false, store.isFavorite("/m/a.flac"));
        check("列表变空", 0, store.favorites().size());

        System.out.println("\n=== 多首收藏 ===");
        store.toggleFavorite("/m/a.flac");
        store.toggleFavorite("/m/b.flac");
        store.toggleFavorite("/m/c.flac");
        check("收藏 3 首", 3, store.favorites().size());
        check("a 在", true, store.isFavorite("/m/a.flac"));
        check("c 在", true, store.isFavorite("/m/c.flac"));
        // 重复收藏同一首不应该重复添加
        store.toggleFavorite("/m/b.flac");   // 取消
        store.toggleFavorite("/m/b.flac");   // 再加
        check("取消失败后重加，仍是 3 首", 3, store.favorites().size());

        System.out.println("\n=== 内置列表不能被删除/改名 ===");
        check("删除被拒绝", false, store.delete(PlaylistStore.FAVORITES_ID));
        check("列表还在", true, store.favorites() != null);
        check("改名被拒绝", false, store.rename(PlaylistStore.FAVORITES_ID, "我喜欢的歌"));
        check("名字没变", "我喜欢", store.favorites().name);

        System.out.println("\n=== 普通列表不受影响 ===");
        Playlist normal = store.create("通勤");
        check("能创建普通列表", true, normal != null);
        check("普通列表可改名", true, store.rename(normal.id, "上班路上"));
        check("改名生效", "上班路上", store.byId(normal.id).name);
        check("普通列表可删除", true, store.delete(normal.id));
        check("删除后找不到", null, store.byId(normal.id));
        check("我喜欢 仍在", true, store.favorites() != null);

        System.out.println("\n=== 收藏列表也在 all() 里 ===");
        boolean found = false;
        for (Playlist p : store.all()) {
            if (PlaylistStore.FAVORITES_ID.equals(p.id)) found = true;
        }
        check("all() 包含我喜欢", true, found);

        System.out.println("\n----------------------------------------");
        System.out.println("通过 " + pass + " · 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
