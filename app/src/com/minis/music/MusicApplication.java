package com.minis.music;

import android.app.Application;
import android.content.Context;

import com.minis.music.data.MusicRepository;

/** 进程级对象宿主：仓库生命周期与进程一致，避免 Activity 持有唯一数据源。 */
public class MusicApplication extends Application {
    private MusicRepository repository;

    @Override
    public void onCreate() {
        super.onCreate();
        repository = new MusicRepository(this);
        repository.initialize();
    }

    public MusicRepository repository() {
        return repository;
    }

    public static MusicRepository repository(Context context) {
        return ((MusicApplication) context.getApplicationContext()).repository();
    }
}
