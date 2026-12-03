package com.hexvai.videomerger;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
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
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Single-screen UI, built entirely in code. */
public class MainActivity extends Activity implements ExportManager.Listener {

    private static final int REQ_PICK = 100;           // + slot index
    private static final int REQ_PERMISSIONS = 200;
    private static final String KEY_URI = "uri";       // + slot index
    private static final int MAX_CONTENT_DP = 640;
    private static final String KEY_START = "trimStart";
    private static final String KEY_END = "trimEnd";
    private static final String KEY_MUTE = "mute";
    private static final String KEY_QUALITY = "quality";
    private static final String KEY_VOLUME = "volume";
    private static final String KEY_SPEED = "speed";
    private static final String KEY_ROT = "rotate";
    private static final float[] VOLUMES = {1f, 0.5f, 0f, 1.5f};
    private static final float[] SPEEDS = {1f, 1.5f, 2f, 0.5f};
    private static final String[] QUALITY_LABELS = {"Original", "1080p", "720p"};
    private static final int[] QUALITY_CAPS = {0, 1080, 720};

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
    private final Button[] slotTrim = new Button[2];
    private final Button[] slotMute = new Button[2];
    private final Button[] qualityButtons = new Button[3];
    private int quality;                                   // index into QUALITY_*
    private final long[] pendingStart = new long[2];       // restored after recreation
    private final long[] pendingEnd = new long[2];
    private final boolean[] pendingMute = new boolean[2];
    private final float[] pendingVolume = {1f, 1f};
    private final float[] pendingSpeed = {1f, 1f};
    private final int[] pendingRot = new int[2];
    private final Button[] slotSpeed = new Button[2];
    private final Button[] slotRotate = new Button[2];
    private EditText nameInput;
    private Button shareButton;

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
            quality = Math.max(0, Math.min(2, savedInstanceState.getInt(KEY_QUALITY, 0)));
            for (int i = 0; i < 2; i++) {
                pendingStart[i] = savedInstanceState.getLong(KEY_START + i, 0);
                pendingEnd[i] = savedInstanceState.getLong(KEY_END + i, 0);
                pendingMute[i] = savedInstanceState.getBoolean(KEY_MUTE + i, false);
                pendingVolume[i] = savedInstanceState.getFloat(KEY_VOLUME + i, 1f);
                pendingSpeed[i] = savedInstanceState.getFloat(KEY_SPEED + i, 1f);
                pendingRot[i] = savedInstanceState.getInt(KEY_ROT + i, 0);
                String s = savedInstanceState.getString(KEY_URI + i);
                if (s != null) loadVideo(i, Uri.parse(s));
            }
        }
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(KEY_QUALITY, quality);
        for (int i = 0; i < 2; i++) {
            if (videos[i] != null) {
                out.putString(KEY_URI + i, videos[i].uri.toString());
                out.putLong(KEY_START + i, videos[i].trimStartMs);
                out.putLong(KEY_END + i, videos[i].trimEndMs);
                out.putBoolean(KEY_MUTE + i, videos[i].muted);
                out.putFloat(KEY_VOLUME + i, videos[i].volume);
                out.putFloat(KEY_SPEED + i, videos[i].speed);
                out.putInt(KEY_ROT + i, videos[i].rotateDegrees);
            }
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

        col.addView(UIHelper.text(this, "Hex Encoder", 26, UIHelper.TEXT, true));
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
        LinearLayout qRow = new LinearLayout(this);
        qRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int q = 0; q < 3; q++) {
            final int index = q;
            qualityButtons[q] = UIHelper.button(this, QUALITY_LABELS[q], false);
            qualityButtons[q].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (export.isBusy()) return;
                    quality = index;
                    export.acknowledge();
                    render();
                }
            });
            qRow.addView(qualityButtons[q], rowParams(q == 0 ? 0 : 8));
        }
        info.addView(qRow, UIHelper.matchWrap(this, 10));

        nameInput = new EditText(this);
        nameInput.setHint("File name (optional)");
        nameInput.setHintTextColor(UIHelper.TEXT_DIM);
        nameInput.setTextColor(UIHelper.TEXT);
        nameInput.setTextSize(14);
        nameInput.setSingleLine(true);
        nameInput.setInputType(InputType.TYPE_CLASS_TEXT);
        info.addView(nameInput, UIHelper.matchWrap(this, 8));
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
        shareButton = UIHelper.button(this, "Share", false);
        shareButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shareOutput();
            }
        });
        resultBox.addView(shareButton, UIHelper.matchWrap(this, 8));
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

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        slotTrim[slot] = UIHelper.button(this, "Trim", false);
        slotTrim[slot].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTrimDialog(slot);
            }
        });
        slotMute[slot] = UIHelper.button(this, "Sound: 100%", false);
        slotMute[slot].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (videos[slot] == null || export.isBusy()) return;
                videos[slot].volume = nextValue(VOLUMES, videos[slot].volume);
                videos[slot].muted = videos[slot].volume <= 0f;
                export.acknowledge();
                render();
            }
        });
        row2.addView(slotTrim[slot], rowParams(0));
        row2.addView(slotMute[slot], rowParams(8));
        card.addView(row2, UIHelper.matchWrap(this, 8));

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        slotSpeed[slot] = UIHelper.button(this, "Speed: 1x", false);
        slotSpeed[slot].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (videos[slot] == null || export.isBusy()) return;
                videos[slot].speed = nextValue(SPEEDS, videos[slot].speed);
                export.acknowledge();
                render();
            }
        });
        slotRotate[slot] = UIHelper.button(this, "Rotate: 0°", false);
        slotRotate[slot].setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (videos[slot] == null || export.isBusy()) return;
                videos[slot].rotateDegrees = (videos[slot].rotateDegrees + 90) % 360;
                export.acknowledge();
                render();
            }
        });
        row3.addView(slotSpeed[slot], rowParams(0));
        row3.addView(slotRotate[slot], rowParams(8));
        card.addView(row3, UIHelper.matchWrap(this, 8));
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
            if (uri != null) {
                int slot = requestCode - REQ_PICK;
                pendingStart[slot] = 0;
                pendingEnd[slot] = 0;
                pendingMute[slot] = false;
        pendingVolume[slot] = 1f;
        pendingSpeed[slot] = 1f;
        pendingRot[slot] = 0;
                loadVideo(slot, uri);
            }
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
                            if (fInfo != null) {
                                fInfo.trimStartMs = pendingStart[slot];
                                fInfo.trimEndMs = pendingEnd[slot];
                                fInfo.muted = pendingMute[slot];
                                fInfo.volume = pendingVolume[slot];
                                fInfo.speed = pendingSpeed[slot];
                                fInfo.rotateDegrees = pendingRot[slot];
                                if (fInfo.trimEndMs > fInfo.durationMs) fInfo.trimEndMs = 0;
                            }
                            pendingStart[slot] = 0;
                            pendingEnd[slot] = 0;
                            pendingMute[slot] = false;
        pendingVolume[slot] = 1f;
        pendingSpeed[slot] = 1f;
        pendingRot[slot] = 0;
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
        pendingStart[slot] = 0;
        pendingEnd[slot] = 0;
        pendingMute[slot] = false;
        pendingVolume[slot] = 1f;
        pendingSpeed[slot] = 1f;
        pendingRot[slot] = 0;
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
        export.start(videos[0], videos[1], QUALITY_CAPS[quality],
                nameInput.getText().toString());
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

    /** Returns the entry after {@code current} in {@code values}, wrapping around. */
    private static float nextValue(float[] values, float current) {
        for (int i = 0; i < values.length; i++) {
            if (Math.abs(values[i] - current) < 0.001f) return values[(i + 1) % values.length];
        }
        return values[0];
    }

    private static String speedLabel(float s) {
        return Math.abs(s - Math.round(s)) < 0.001f ? Math.round(s) + "x" : s + "x";
    }

    private void shareOutput() {
        Uri out = export.getOutputUri();
        if (out == null) return;
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("video/mp4");
        send.putExtra(Intent.EXTRA_STREAM, out);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(send, "Share merged video"));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No app available to share the video.", Toast.LENGTH_LONG).show();
        }
    }

    private void showTrimDialog(final int slot) {
        final VideoInfo v = videos[slot];
        if (v == null || export.isBusy()) return;
        final int pad = UIHelper.dp(this, 20);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);

        TextView hint = new TextView(this);
        hint.setText("Length " + UIHelper.formatDuration(v.durationMs)
                + ". Use seconds (12.5) or mm:ss (1:05). Leave end empty for the full video.");
        box.addView(hint);

        final EditText start = new EditText(this);
        start.setHint("Start (default 0)");
        start.setInputType(InputType.TYPE_CLASS_TEXT);
        if (v.trimStartMs > 0) start.setText(formatEditable(v.trimStartMs));
        box.addView(start);

        final EditText end = new EditText(this);
        end.setHint("End (default full length)");
        end.setInputType(InputType.TYPE_CLASS_TEXT);
        if (v.trimEndMs > 0 && v.trimEndMs < v.durationMs) end.setText(formatEditable(v.trimEndMs));
        box.addView(end);

        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Trim " + (slot == 0 ? "first" : "second") + " video")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Reset", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        v.trimStartMs = 0;
                        v.trimEndMs = 0;
                        export.acknowledge();
                        render();
                    }
                })
                .setPositiveButton("Apply", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        long s = parseTime(start.getText().toString(), 0);
                        long e = parseTime(end.getText().toString(), 0);
                        if (s < 0 || e < 0) {
                            Toast.makeText(MainActivity.this, "Invalid time format.", Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (e == 0 || e >= v.durationMs) e = 0;
                        long endEff = e == 0 ? v.durationMs : e;
                        if (s >= endEff || endEff - s < 500) {
                            Toast.makeText(MainActivity.this,
                                    "Start must be at least 0.5 s before the end.", Toast.LENGTH_LONG).show();
                            return;
                        }
                        v.trimStartMs = s;
                        v.trimEndMs = e;
                        export.acknowledge();
                        render();
                    }
                })
                .show();
    }

    /** "12.5", "75" or "1:15" → milliseconds; empty → def; invalid → -1. */
    private static long parseTime(String raw, long def) {
        String t = raw == null ? "" : raw.trim();
        if (t.isEmpty()) return def;
        try {
            double seconds = 0;
            for (String part : t.split(":")) {
                seconds = seconds * 60 + Double.parseDouble(part.trim());
            }
            return seconds < 0 ? -1 : Math.round(seconds * 1000);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String formatEditable(long ms) {
        long totalSec = ms / 1000;
        long frac = ms % 1000;
        String base = (totalSec / 60) + ":" + String.format(Locale.US, "%02d", totalSec % 60);
        return frac == 0 ? base : base + String.format(Locale.US, ".%03d", frac).replaceAll("0+$", "");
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
                slotMeta[i].setText((v.isTrimmed()
                        ? UIHelper.formatDuration(v.effectiveDurationMs()) + " of " + UIHelper.formatDuration(v.durationMs)
                        : UIHelper.formatDuration(v.durationMs)) + "  ·  "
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
            UIHelper.setEnabledLook(slotTrim[i], v != null && !busy);
            slotTrim[i].setText(v != null && v.isTrimmed() ? "Trim ✓" : "Trim");
            UIHelper.setEnabledLook(slotMute[i], v != null && v.hasAudio && !busy);
            slotMute[i].setText(v == null || !v.hasAudio ? "No sound"
                    : v.muted ? "Sound: off" : "Sound: " + Math.round(v.volume * 100) + "%");
            UIHelper.setEnabledLook(slotSpeed[i], v != null && !busy);
            slotSpeed[i].setText("Speed: " + speedLabel(v == null ? 1f : v.speed));
            UIHelper.setEnabledLook(slotRotate[i], v != null && !busy);
            slotRotate[i].setText("Rotate: " + (v == null ? 0 : v.rotateDegrees) + "°");
        }

        boolean both = videos[0] != null && videos[1] != null;
        UIHelper.setEnabledLook(swapButton, both && !busy);

        if (both) {
            VideoMerger.Plan plan = VideoMerger.plan(videos[0], videos[1], true, QUALITY_CAPS[quality]);
            infoText.setText(plan.summary);
            String length = "Output length: "
                    + UIHelper.formatDuration(VideoMerger.outputDurationMs(videos[0], videos[1])) + ". ";
            infoNote.setText(length + (plan.limitation.isEmpty()
                    ? "Both videos are compatible, so they are joined without any quality loss."
                    : plan.limitation));
            infoNote.setVisibility(View.VISIBLE);
        } else {
            infoText.setText("MP4 · select two videos");
            infoNote.setText("");
            infoNote.setVisibility(View.GONE);
        }

        for (int q = 0; q < 3; q++) {
            boolean sel = q == quality;
            qualityButtons[q].setBackground(new android.graphics.drawable.RippleDrawable(
                    ColorStateList.valueOf(0x33FFFFFF),
                    UIHelper.rounded(this, sel ? UIHelper.ACCENT : 0xFF252833, 14), null));
            qualityButtons[q].setTextColor(sel ? 0xFFFFFFFF : UIHelper.TEXT);
            UIHelper.setEnabledLook(qualityButtons[q], !busy);
        }

        UIHelper.setEnabledLook(mergeButton, both && !busy && !analyzing[0] && !analyzing[1]);
        mergeButton.setText(busy ? "Merging…" : "Merge Videos");

        if (busy) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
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
            shareButton.setVisibility(st == ExportManager.State.SUCCESS ? View.VISIBLE : View.GONE);
        }
    }
}
