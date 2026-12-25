package com.minis.probe;

import android.app.Activity;
import android.media.MediaPlayer;
import android.media.MediaMetadataRetriever;
import android.media.session.MediaSession;
import android.os.Bundle;
import android.graphics.Bitmap;
import android.graphics.RenderEffect;
import android.widget.TextView;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        MediaSession s = new MediaSession(this, "probe");
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        MediaPlayer p = new MediaPlayer();
        TextView t = new TextView(this);
        t.setText("probe " + s.getClass().getSimpleName() + p.getClass().getSimpleName()
                  + r.getClass().getSimpleName() + (RenderEffect.class != null ? " blur-ok" : ""));
        setContentView(t);
        s.release();
    }
}
