package com.hexvai.videomerger;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Single-screen UI, built entirely in code. */
public class MainActivity extends Activity implements ExportManager.Listener {

    private static final int REQ_PICK = 100;           // + slot index
    private static final int REQ_PERMISSIONS = 200;
    private static final String KEY_URI = "uri";       // + slot index
    private static final int MAX_CONTENT_DP = 640;

    private final VideoInfo[] videos = new VideoInfo[2];
    private final boolean[] analyzing = new boolean[2];
    private final int[] analyzeToken = new int[2];

    private final ExecutorService analyzer = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private ExportManager export;
    private PreviewPlayer preview;

    // Slot views
    private final TextView[] slotTitle = new TextView[2];
    private final TextView[] slotName = new TextView[2];
    private final TextView[] slotMeta = new TextView[2];
    private final TextView[] slotMeta2 = new TextView[2];
    private final Button[] slotPick = new Button[2];
    private final Button[] slotPreview = new Button[2];
    private final Button[] slotRemove = new Button[2];

    private Button swapButton;
    private TextView infoText;
    private TextView infoNote;
    private Button mergeButton;
    private LinearLayout progressBox;
    private ProgressBar progressBar;
    private TextView progressText;
    private Button cancelButton;
    private LinearLayout resultBox;
    private TextView resultTitle;
    private TextView resultDetail;
    private Button viewButton;

    private boolean askedNotificationPermission;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(UIHelper.BG);
        getWindow().setNavigationBarColor(UIHelper.BG);
        export = ExportManager.get(this);
        buildUi();

        if (savedInstanceState != null) {
            for (int i = 0; i < 2; i++) {
                String s = savedInstanceState.getString(KEY_URI + i);
                if (s != null) loadVideo(i, Uri.parse(s));
            }
        }
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        for (int i = 0; i < 2; i++) {
            if (videos[i] != null) out.putString(KEY_URI + i, videos[i].uri.toString());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        export.setListener(this);   // also pushes the current state immediately
    }

    @Override
    protected void onPause() {
        export.setListener(null);
        super.onPause();
    }

    @Override
    protected void onStop() {
        preview.release();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        analyzer.shutdownNow();
        preview.release();
        super.onDestroy();
    }

    @Override
    public void onExportUpdated(ExportManager manager) {
        render();
    }

    // ------------------------------------------------------------------ UI construction

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UIHelper.BG);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);

        FrameLayout holder = new FrameLayout(this);
        scroll.addView(holder, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = UIHelper.dp(this, 20);
        col.setPadding(pad, UIHelper.dp(this, 28), pad, UIHelper.dp(this, 32));
        FrameLayout.LayoutParams colLp = new FrameLayout.LayoutParams(
                Math.min(getResources().getDisplayMetrics().widthPixels,
                        UIHelper.dp(this, MAX_CONTENT_DP)),
                FrameLayout.LayoutParams.WRAP_CONTENT);
        colLp.gravity = Gravity.CENTER_HORIZONTAL;
        holder.addView(col, colLp);

        // Make the column follow window width changes (rotation, split screen).
        holder.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                int w = Math.min(r - l, UIHelper.dp(MainActivity.this, MAX_CONTENT_DP));
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) col.getLayoutParams();
                if (lp.width != w && w > 0) {
                    lp.width = w;
                    col.setLayoutParams(lp);
                }
            }
        });

        col.addView(UIHelper.text(this, "Simple Video Merger", 26, UIHelper.TEXT, true));
        TextView sub = UIHelper.text(this, "Join two videos into one MP4 – no re-encoding when possible.",
                14, UIHelper.TEXT_DIM, false);
        col.addView(sub, UIHelper.matchWrap(this, 6));

        for (int i = 0; i < 2; i++) {
            col.addView(buildSlot(i), UIHelper.matchWrap(this, i == 0 ? 24 : 12));
        }

        swapButton = UIHelper.button(this, "⇅  Swap order", false);
        swapButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                swapVideos();
            }
        });
        col.addView(swapButton, UIHelper.matchWrap(this, 12));

        preview = new PreviewPlayer(this);
        col.addView(preview.getView(), UIHelper.matchWrap(this, 12));

        // Output info card
        LinearLayout info = UIHelper.card(this);
        info.addView(UIHelper.text(this, "OUTPUT", 12, UIHelper.TEXT_DIM, true));
        infoText = UIHelper.text(this, "MP4 · select two videos", 15, UIHelper.TEXT, false);
        info.addView(infoText, UIHelper.matchWrap(this, 6));
        infoNote = UIHelper.text(this, "", 13, UIHelper.TEXT_DIM, false);
        infoNote.setLineSpacing(0, 1.15f);
        info.addView(infoNote, UIHelper.matchWrap(this, 6));
        col.addView(info, UIHelper.matchWrap(this, 12));

        mergeButton = UIHelper.button(this, "Merge Videos", true);
        mergeButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onMergeClicked();
            }
        });
        col.addView(mergeButton, UIHelper.matchWrap(this, 16));

        // Progress
        progressBox = UIHelper.card(this);
        progressText = UIHelper.text(this, "0%", 15, UIHelper.TEXT, true);
        progressBox.addView(progressText);
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(ColorStateList.valueOf(UIHelper.ACCENT));
        progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(UIHelper.OUTLINE));
        progressBar.setIndeterminateTintList(ColorStateList.valueOf(UIHelper.ACCENT));
        progressBox.addView(progressBar, UIHelper.matchWrap(this, 10));
        cancelButton = UIHelper.button(this, "Cancel export", false);
        cancelButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                export.cancel();
            }
        });
        progressBox.addView(cancelButton, UIHelper.matchWrap(this, 12));
        col.addView(progressBox, UIHelper.matchWrap(this, 12));

        // Result
        resultBox = UIHelper.card(this);
        resultTitle = UIHelper.text(this, "", 15, UIHelper.TEXT, true);
        resultBox.addView(resultTitle);
        resultDetail = UIHelper.text(this, "", 13, UIHelper.TEXT_DIM, false);
        resultDetail.setLineSpacing(0, 1.15f);
        resultBox.addView(resultDetail, UIHelper.matchWrap(this, 6));
        viewButton = UIHelper.button(this, "Open video", false);
        viewButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openOutput();
            }
        });
        resultBox.addView(viewButton, UIHelper.matchWrap(this, 12));
        col.addView(resultBox, UIHelper.matchWrap(this, 12));

        setContentView(scroll);
    }

    private View buildSlot(final int slot) {
        LinearLayout card = UIHelper.card(this);
        slotTitle[slot] = UIHelper.text(this, slot == 0 ? "FIRST VIDEO" : "SECOND VIDEO",
                12, UIHelper.ACCENT, true);
        card.addView(slotTitle[slot]);

        slotName[slot] = UIHelper.text(this, "", 16, UIHelper.TEXT, true);
        slotName[slot].setSingleLine(true);
        slotName[slot].setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        card.addView(slotName[slot], UIHelper.matchWrap(this, 8));

        slotMeta[slot] = UIHelper.text(this, "", 13, UIHelper.TEXT_DIM, false);
        card.addView(slotMeta[slot], UIHelper.matchWrap(this, 4));
        slotMeta2[slot] = UIHelper.text(this, "", 13, UIHelper.TEXT_DIM, false);
        card.addView(slotMeta2[slot], UIHelper.matchWrap(this, 2));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        slotPick[slot] = UIHelper.button(this, "Select", true);
        slotPick[slot].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                VideoPicker.pick(MainActivity.this, REQ_PICK + slot);
            }
        });
        slotPreview[slot] = UIHelper.button(this, "Preview", false);
        slotPreview[slot].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (videos[slot] != null) preview.show(videos[slot].uri, videos[slot].displayName);
            }
        });
        slotRemove[slot] = UIHelper.button(this, "Remove", false);
        slotRemove[slot].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                removeVideo(slot);
            }
        });

        row.addView(slotPick[slot], rowParams(0));
        row.addView(slotPreview[slot], rowParams(8));
        row.addView(slotRemove[slot], rowParams(8));
        card.addView(row, UIHelper.matchWrap(this, 14));
        return card;
    }

    private LinearLayout.LayoutParams rowParams(int leftDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = UIHelper.dp(this, leftDp);
        return lp;
    }

    // ------------------------------------------------------------------ actions

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK || requestCode == REQ_PICK + 1) {
            Uri uri = VideoPicker.handleResult(this, resultCode, data);
            if (uri != null) loadVideo(requestCode - REQ_PICK, uri);
        }
    }

    private void loadVideo(final int slot, final Uri uri) {
        final int token = ++analyzeToken[slot];
        analyzing[slot] = true;
        stopPreviewIfShowing(slot);
        videos[slot] = null;
        export.acknowledge();
        render();
        try {
            analyzer.execute(new Runnable() {
                @Override
                public void run() {
                    VideoInfo info = null;
                    String error = null;
                    try {
                        info = VideoAnalyzer.analyze(getApplicationContext(), uri);
                    } catch (IOException e) {
                        error = e.getMessage() != null ? e.getMessage() : "Could not read this video.";
                    } catch (RuntimeException e) {
                        error = "Could not read this video.";
                    }
                    final VideoInfo fInfo = info;
                    final String fError = error;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isDestroyed() || token != analyzeToken[slot]) return;
                            analyzing[slot] = false;
                            videos[slot] = fInfo;
                            if (fError != null) {
                                Toast.makeText(MainActivity.this, fError, Toast.LENGTH_LONG).show();
                            }
                            render();
                        }
                    });
                }
            });
        } catch (RuntimeException rejected) {
            analyzing[slot] = false;   // executor already shut down (activity closing)
        }
    }

    private void removeVideo(int slot) {
        if (export.isBusy()) return;
        analyzeToken[slot]++;
        analyzing[slot] = false;
        stopPreviewIfShowing(slot);
        videos[slot] = null;
        export.acknowledge();
        render();
    }

    private void swapVideos() {
        if (export.isBusy() || videos[0] == null || videos[1] == null) return;
        VideoInfo t = videos[0];
        videos[0] = videos[1];
        videos[1] = t;
        export.acknowledge();
        render();
    }

    private void stopPreviewIfShowing(int slot) {
        if (videos[slot] != null && videos[slot].uri.equals(preview.getCurrentUri())) {
            preview.hide();
        }
    }

    private void onMergeClicked() {
        if (export.isBusy() || videos[0] == null || videos[1] == null) return;
        if (!ensurePermissions()) return;   // continues from onRequestPermissionsResult
        startExport();
    }

    private void startExport() {
        if (export.isBusy() || videos[0] == null || videos[1] == null) return;
        preview.release();
        export.start(videos[0], videos[1]);
    }

    /** Returns true when the export can start right now. */
    private boolean ensurePermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_PERMISSIONS);
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !askedNotificationPermission
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            askedNotificationPermission = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_PERMISSIONS);
            return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSIONS) return;
        for (int i = 0; i < permissions.length; i++) {
            if (Manifest.permission.WRITE_EXTERNAL_STORAGE.equals(permissions[i])
                    && (i >= grantResults.length || grantResults[i] != PackageManager.PERMISSION_GRANTED)) {
                Toast.makeText(this, "Storage permission is required to save the video to the Gallery.",
                        Toast.LENGTH_LONG).show();
                return;
            }
        }
        // Notification permission is optional; continue either way (re-checks storage first).
        onMergeClicked();
    }

    private void openOutput() {
        Uri out = export.getOutputUri();
        if (out == null) return;
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(out, "video/mp4")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No app available to play the video. Find it in your Gallery.",
                    Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------------------------ rendering

    private void render() {
        boolean busy = export.isBusy();
        ExportManager.State st = export.getState();

        for (int i = 0; i < 2; i++) {
            VideoInfo v = videos[i];
            if (analyzing[i]) {
                slotName[i].setText("Reading video…");
                slotName[i].setTextColor(UIHelper.TEXT_DIM);
                slotMeta[i].setText("");
                slotMeta2[i].setText("");
            } else if (v == null) {
                slotName[i].setText("No video selected");
                slotName[i].setTextColor(UIHelper.TEXT_DIM);
                slotMeta[i].setText("Tap Select to choose a video from your device.");
                slotMeta2[i].setText("");
            } else {
                slotName[i].setText(v.displayName);
                slotName[i].setTextColor(UIHelper.TEXT);
                slotMeta[i].setText(UIHelper.formatDuration(v.durationMs) + "  ·  "
                        + v.orientedWidth() + "×" + v.orientedHeight() + "  ·  "
                        + UIHelper.formatSize(v.sizeBytes));
                slotMeta2[i].setText(v.videoCodecLabel() + "  ·  " + UIHelper.formatFps(v.frameRate)
                        + "  ·  " + UIHelper.formatBitrate(v.videoBitrate > 0 ? v.videoBitrate : v.totalBitrate)
                        + "  ·  " + v.audioCodecLabel()
                        + (v.rotation != 0 ? "  ·  rotated " + v.rotation + "°" : ""));
            }
            slotPick[i].setText(v == null ? "Select" : "Replace");
            UIHelper.setEnabledLook(slotPick[i], !busy);
            UIHelper.setEnabledLook(slotPreview[i], v != null);
            UIHelper.setEnabledLook(slotRemove[i], v != null && !busy);
        }

        boolean both = videos[0] != null && videos[1] != null;
        UIHelper.setEnabledLook(swapButton, both && !busy);

        if (both) {
            VideoMerger.Plan plan = VideoMerger.plan(videos[0], videos[1], true);
            infoText.setText(plan.summary);
            infoNote.setText(plan.limitation.isEmpty()
                    ? "Both videos are compatible, so they are joined without any quality loss."
                    : plan.limitation);
            infoNote.setVisibility(View.VISIBLE);
        } else {
            infoText.setText("MP4 · select two videos");
            infoNote.setText("");
            infoNote.setVisibility(View.GONE);
        }

        UIHelper.setEnabledLook(mergeButton, both && !busy && !analyzing[0] && !analyzing[1]);
        mergeButton.setText(busy ? "Merging…" : "Merge Videos");

        progressBox.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (busy) {
            boolean saving = st == ExportManager.State.SAVING;
            progressBar.setIndeterminate(saving);
            progressBar.setProgress(export.getProgress());
            progressText.setText(saving ? export.getStatusLine()
                    : export.getStatusLine() + "  " + export.getProgress() + "%");
            UIHelper.setEnabledLook(cancelButton, !saving);
        }

        boolean showResult = st == ExportManager.State.SUCCESS || st == ExportManager.State.ERROR
                || st == ExportManager.State.CANCELLED;
        resultBox.setVisibility(showResult ? View.VISIBLE : View.GONE);
        if (showResult) {
            resultTitle.setText(export.getStatusLine());
            resultTitle.setTextColor(st == ExportManager.State.SUCCESS ? UIHelper.SUCCESS
                    : st == ExportManager.State.ERROR ? UIHelper.ERROR : UIHelper.TEXT);
            resultDetail.setText(export.getDetailLine());
            resultDetail.setVisibility(export.getDetailLine().isEmpty() ? View.GONE : View.VISIBLE);
            viewButton.setVisibility(st == ExportManager.State.SUCCESS ? View.VISIBLE : View.GONE);
        }
    }
}
