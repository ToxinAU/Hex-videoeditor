package com.hexvai.videomerger;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

/**
 * Small inline preview (ExoPlayer on a SurfaceView, play/pause + seek bar).
 * One shared instance previews whichever video was last chosen; the player is only created
 * on demand and released in {@link #release()} to stay light on low-end devices.
 */
public final class PreviewPlayer {

    private final Context context;
    private final LinearLayout root;
    private final TextView title;
    private final SurfaceView surface;
    private final Button playPause;
    private final SeekBar seek;
    private final TextView time;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private ExoPlayer player;
    private Uri currentUri;
    private boolean userSeeking;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            handler.postDelayed(this, 500);
        }
    };

    public PreviewPlayer(Context context) {
        this.context = context;
        root = UIHelper.card(context);
        root.setVisibility(View.GONE);

        title = UIHelper.text(context, "Preview", 13, UIHelper.TEXT_DIM, false);
        root.addView(title);

        // 16:9 frame, capped in height so it also behaves in landscape.
        FrameLayout frame = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int w = MeasureSpec.getSize(widthSpec);
                int h = Math.min(w * 9 / 16, UIHelper.dp(getContext(), 260));
                super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            }
        };
        frame.setBackground(UIHelper.rounded(context, 0xFF000000, 12));
        surface = new SurfaceView(context);
        frame.addView(surface, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(frame, UIHelper.matchWrap(context, 10));

        LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);

        playPause = UIHelper.button(context, "Pause", false);
        playPause.setMinimumHeight(UIHelper.dp(context, 40));
        playPause.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggle();
            }
        });
        controls.addView(playPause, new LinearLayout.LayoutParams(
                UIHelper.dp(context, 84), LinearLayout.LayoutParams.WRAP_CONTENT));

        seek = new SeekBar(context);
        seek.setMax(1000);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && player != null && player.getDuration() > 0) {
                    player.seekTo(player.getDuration() * progress / 1000L);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                userSeeking = false;
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        slp.leftMargin = UIHelper.dp(context, 8);
        controls.addView(seek, slp);

        time = UIHelper.text(context, "00:00", 12, UIHelper.TEXT_DIM, false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = UIHelper.dp(context, 8);
        controls.addView(time, tlp);

        root.addView(controls, UIHelper.matchWrap(context, 10));
    }

    public View getView() {
        return root;
    }

    /** Starts (or restarts) playback of the given video. */
    public void show(Uri uri, String name) {
        root.setVisibility(View.VISIBLE);
        title.setText("Previewing: " + name);
        if (player == null) {
            player = new ExoPlayer.Builder(context).build();
            player.setVideoSurfaceView(surface);
            player.addListener(new Player.Listener() {
                @Override
                public void onPlayerError(PlaybackException error) {
                    title.setText("Cannot preview this video on this device.");
                    playPause.setText("Play");
                }

                @Override
                public void onIsPlayingChanged(boolean isPlaying) {
                    playPause.setText(isPlaying ? "Pause" : "Play");
                }
            });
        }
        if (!uri.equals(currentUri)) {
            currentUri = uri;
            player.setMediaItem(MediaItem.fromUri(uri));
            player.prepare();
        }
        player.setPlayWhenReady(true);
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    /** Hides the preview and frees the codec (e.g. when its video was removed or swapped away). */
    public void hide() {
        release();
        root.setVisibility(View.GONE);
    }

    /** Releases the player but keeps the view state; safe to call from onStop. */
    public void release() {
        handler.removeCallbacks(ticker);
        if (player != null) {
            player.release();
            player = null;
        }
        currentUri = null;
        playPause.setText("Play");
    }

    public Uri getCurrentUri() {
        return currentUri;
    }

    private void toggle() {
        if (player == null) return;
        if (player.isPlaying()) {
            player.pause();
        } else {
            if (player.getPlaybackState() == Player.STATE_ENDED) player.seekTo(0);
            player.play();
        }
    }

    private void updateProgress() {
        if (player == null) return;
        long dur = player.getDuration();
        long pos = player.getCurrentPosition();
        if (dur > 0 && !userSeeking) {
            seek.setProgress((int) (pos * 1000L / dur));
        }
        time.setText(UIHelper.formatDuration(pos) + " / " + UIHelper.formatDuration(Math.max(dur, 0)));
    }
}
