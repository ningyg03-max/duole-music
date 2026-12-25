package com.minis.music.util;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;

import com.minis.music.data.Prefs;

/** 在 Chrome 中打开 24bit.net；不注入脚本，也不尝试绕过验证。 */
public final class OnlineMusicLauncher {
    public static final String URL_24BIT = "https://www.24bit.net/";

    private OnlineMusicLauncher() {}

    public static boolean open(Activity activity) {
        Uri uri = Uri.parse(URL_24BIT);
        String[] browsers = {"com.android.chrome", "com.chrome.beta",
                "com.chrome.dev", "com.chrome.canary"};
        Throwable last = null;
        for (String pkg : browsers) {
            try {
                Intent browser = new Intent(Intent.ACTION_VIEW, uri);
                browser.addCategory(Intent.CATEGORY_BROWSABLE);
                browser.setPackage(pkg);
                browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                ResolveInfo ri = activity.getPackageManager()
                        .resolveActivity(browser, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
                if (ri == null || ri.activityInfo == null) continue;
                browser.setClassName(ri.activityInfo.packageName, ri.activityInfo.name);
                PendingIntent.getActivity(activity, 4102, browser,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE).send();
                Prefs.setOnlineChromeStarted(activity);
                CrashLog.log("Online", "opened " + ri.activityInfo.name);
                return true;
            } catch (Throwable e) {
                last = e;
            }
        }
        try {
            Intent fallback = new Intent(Intent.ACTION_VIEW, uri);
            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent.getActivity(activity, 4103, fallback,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE).send();
            Prefs.setOnlineChromeStarted(activity);
            CrashLog.log("Online", "opened default browser");
            return true;
        } catch (Throwable e) {
            CrashLog.soft("Online.launch", last == null ? e : last);
            return false;
        }
    }
}
