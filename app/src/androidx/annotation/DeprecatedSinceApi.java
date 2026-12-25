package androidx.annotation;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * 空注解 stub。
 *
 * 原类来自 annotation-experimental（Kotlin 产物，会连带拉进 kotlin-stdlib 1.7MB）。
 * 全项目只有 androidx.core 的 NotificationCompatSideChannelService（Wear 专用）
 * 引用它，而我们根本不用那个类。
 * 注解纯属元数据，运行时没有任何行为 —— 提供一个空实现即可，零成本。
 */
@Retention(RetentionPolicy.CLASS)
public @interface DeprecatedSinceApi {
    int api();

    String message() default "";
}
