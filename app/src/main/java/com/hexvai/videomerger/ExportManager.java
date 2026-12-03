package com.hexvai.videomerger;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;

import androidx.media3.transformer.Composition;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Process-wide owner of the running export. Survives Activity recreation: the Activity only
 * observes {@link Listener} updates. All public methods must be called on the main thread.
 */
public final class ExportManager {

    public enum State { IDLE, RUNNING, SAVING, SUCCESS, ERROR, CANCELLED }

    public interface Listener {
        void onExportUpdated(ExportManager manager);
    }

    private static ExportManager instance;

    public static synchronized ExportManager get(Context context) {
        if (instance == null) instance = new ExportManager(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ProgressHolder progressHolder = new ProgressHolder();

    private Listener listener;
    private State state = State.IDLE;
    private int progress;
    private String statusLine = "";
    private String detailLine = "";
    private Uri outputUri;

    private VideoInfo first;
    private VideoInfo second;
    private Transformer transformer;
    private int runToken;
    private File tempFile;
    private boolean attemptedFallback;
    private VideoMerger.Plan activePlan;
    private int maxShortSide;
    private String outputName = "";

    private final Runnable progressPoller = new Runnable() {
        @Override
        public void run() {
            if (state != State.RUNNING || transformer == null) return;
            int s = transformer.getProgress(progressHolder);
            if (s == Transformer.PROGRESS_STATE_AVAILABLE) {
                progress = progressHolder.progress;
                ExportService.updateProgress(app, progress + "%", progress);
                notifyListener();
            }
            main.postDelayed(this, 500);
        }
    };

    private ExportManager(Context app) {
        this.app = app;
    }

    // ------------------------------------------------------------------ observation

    public void setListener(Listener l) {
        this.listener = l;
        if (l != null) l.onExportUpdated(this);
    }

    public State getState() { return state; }
    public int getProgress() { return progress; }
    public String getStatusLine() { return statusLine; }
    public String getDetailLine() { return detailLine; }
    public Uri getOutputUri() { return outputUri; }
    public boolean isBusy() { return state == State.RUNNING || state == State.SAVING; }

    /** Returns to IDLE after the user has seen a finished/failed/cancelled result. */
    public void acknowledge() {
        if (!isBusy() && state != State.IDLE) {
            state = State.IDLE;
            statusLine = "";
            detailLine = "";
            progress = 0;
            outputUri = null;
            notifyListener();
        }
    }

    // ------------------------------------------------------------------ control

    /** Starts exporting. Ignored (returns false) if an export is already running. */
    public boolean start(VideoInfo a, VideoInfo b, int maxShortSideLimit, String fileName) {
        if (isBusy()) return false;
        first = a;
        second = b;
        maxShortSide = maxShortSideLimit;
        outputName = fileName == null ? "" : fileName;
        outputUri = null;
        progress = 0;
        attemptedFallback = false;
        detailLine = "";

        cleanTempDir();
        File dir = tempDir();
        if (!dir.exists() && !dir.mkdirs()) {
            fail("Could not create a temporary folder.", "Check that the device storage is available.");
            return false;
        }
        long needed = 0;
        if (a.sizeBytes > 0) needed += a.sizeBytes;
        if (b.sizeBytes > 0) needed += b.sizeBytes;
        needed = (long) (needed * 1.15) + 32L * 1024 * 1024;
        long free;
        try {
            free = new StatFs(dir.getAbsolutePath()).getAvailableBytes();
        } catch (RuntimeException e) {
            free = Long.MAX_VALUE;
        }
        if (free < needed) {
            fail("Not enough free storage.",
                    "About " + UIHelper.formatSize(needed) + " of free space is needed; only "
                            + UIHelper.formatSize(free) + " is available.");
            return false;
        }
        tempFile = new File(dir, "merge_" + System.currentTimeMillis() + ".mp4");

        state = State.RUNNING;
        statusLine = "Merging…";
        ExportService.start(app);
        launchAttempt(true);
        return true;
    }

    public void cancel() {
        if (state != State.RUNNING) return;
        runToken++;
        stopPolling();
        if (transformer != null) {
            try {
                transformer.cancel();
            } catch (RuntimeException ignored) {
                // already finished
            }
            transformer = null;
        }
        deleteTemp();
        state = State.CANCELLED;
        statusLine = "Export cancelled.";
        detailLine = "";
        ExportService.stop(app);
        notifyListener();
    }

    // ------------------------------------------------------------------ internals

    private void launchAttempt(boolean allowCopy) {
        final int token = ++runToken;
        activePlan = VideoMerger.plan(first, second, allowCopy, maxShortSide);
        if (tempFile.exists()) //noinspection ResultOfMethodCallIgnored
            tempFile.delete();
        try {
            Transformer.Listener l = new Transformer.Listener() {
                @Override
                public void onCompleted(Composition composition, ExportResult result) {
                    if (token == runToken) onTransformDone(result);
                }

                @Override
                public void onError(Composition composition, ExportResult result, ExportException e) {
                    if (token == runToken) onTransformError(e);
                }
            };
            transformer = VideoMerger.createTransformer(app, activePlan, l);
            detailLine = activePlan.summary;
            statusLine = activePlan.copiesAnything() ? "Merging (stream copy)…" : "Merging (re-encoding)…";
            notifyListener();
            transformer.start(VideoMerger.buildComposition(first, second, activePlan), tempFile.getAbsolutePath());
            main.removeCallbacks(progressPoller);
            main.postDelayed(progressPoller, 300);
        } catch (RuntimeException e) {
            // Thrown synchronously for invalid configurations.
            if (allowCopy && activePlan.copiesAnything()) {
                launchAttempt(false);
            } else {
                fail("Could not start the export.", describe(e));
            }
        }
    }

    private void onTransformError(ExportException e) {
        stopPolling();
        transformer = null;
        if (!attemptedFallback && activePlan != null && activePlan.copiesAnything()) {
            attemptedFallback = true;
            progress = 0;
            statusLine = "Stream copy not possible – re-encoding…";
            notifyListener();
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (state == State.RUNNING) launchAttempt(false);
                }
            });
            return;
        }
        deleteTemp();
        fail("Export failed.", friendly(e));
    }

    private void onTransformDone(final ExportResult result) {
        stopPolling();
        transformer = null;
        state = State.SAVING;
        progress = 100;
        statusLine = "Saving to Gallery…";
        ExportService.updateProgress(app, "Saving to Gallery…", 100);
        notifyListener();

        final File src = tempFile;
        final String targetName = outputName;
        final VideoMerger.Plan plan = activePlan;
        final int token = runToken;
        io.execute(new Runnable() {
            @Override
            public void run() {
                Uri saved = null;
                String error = null;
                try {
                    saved = GallerySaver.save(app, src, targetName);
                } catch (IOException e) {
                    error = e.getMessage() != null ? e.getMessage() : "Unknown storage error.";
                } catch (RuntimeException e) {
                    error = describe(e);
                }
                final Uri fSaved = saved;
                final String fError = error;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != runToken || state != State.SAVING) return;
                        deleteTemp();
                        ExportService.stop(app);
                        if (fSaved == null) {
                            fail("Could not save to Gallery.", fError);
                            return;
                        }
                        outputUri = fSaved;
                        state = State.SUCCESS;
                        statusLine = "Saved to Gallery (Movies/HexEncoder).";
                        detailLine = describeResult(result, plan);
                        ExportService.showResult(app, "Merge complete", statusLine);
                        notifyListener();
                    }
                });
            }
        });
    }

    private String describeResult(ExportResult r, VideoMerger.Plan plan) {
        boolean videoCopied = r.videoConversionProcess == ExportResult.CONVERSION_PROCESS_TRANSMUXED;
        boolean audioCopied = r.audioConversionProcess == ExportResult.CONVERSION_PROCESS_TRANSMUXED;
        boolean noAudio = r.audioConversionProcess == ExportResult.CONVERSION_PROCESS_NA;
        StringBuilder sb = new StringBuilder();
        sb.append(videoCopied
                ? "Video: original stream copied, not re-encoded."
                : "Video: re-encoded (high quality, not lossless).");
        sb.append(' ');
        if (noAudio) {
            sb.append("No audio track.");
        } else {
            sb.append(audioCopied
                    ? "Audio: original stream copied."
                    : "Audio: re-encoded to AAC.");
        }
        if (r.width > 0 && r.height > 0) sb.append(" Output ").append(r.width).append("×").append(r.height).append(".");
        if (r.fileSizeBytes > 0) sb.append(" Size ").append(UIHelper.formatSize(r.fileSizeBytes)).append(".");
        if (!(videoCopied && (audioCopied || noAudio)) && plan != null && !plan.limitation.isEmpty()) {
            sb.append("\n").append(plan.limitation);
        }
        return sb.toString();
    }

    private void fail(String status, String detail) {
        state = State.ERROR;
        statusLine = status;
        detailLine = detail == null ? "" : detail;
        ExportService.stop(app);
        ExportService.showResult(app, "Merge failed", status + (detail != null ? " " + detail : ""));
        notifyListener();
    }

    private String friendly(ExportException e) {
        switch (e.errorCode) {
            case ExportException.ERROR_CODE_IO_FILE_NOT_FOUND:
                return "A selected video can no longer be found. Re-select it and try again.";
            case ExportException.ERROR_CODE_IO_NO_PERMISSION:
                return "Access to a selected video was lost. Re-select it and try again.";
            case ExportException.ERROR_CODE_DECODER_INIT_FAILED:
            case ExportException.ERROR_CODE_DECODING_FAILED:
            case ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED:
                return "This device cannot decode one of the videos (unsupported codec or profile).";
            case ExportException.ERROR_CODE_ENCODER_INIT_FAILED:
            case ExportException.ERROR_CODE_ENCODING_FAILED:
            case ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED:
                return "This device could not encode the merged video at this resolution or format.";
            case ExportException.ERROR_CODE_MUXING_FAILED:
                return "Writing the MP4 file failed. Check free storage and try again.";
            default:
                return "Error " + e.getErrorCodeName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
        }
    }

    private static String describe(Throwable t) {
        return t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
    }

    private void stopPolling() {
        main.removeCallbacks(progressPoller);
    }

    private File tempDir() {
        return new File(app.getCacheDir(), "merge");
    }

    private void cleanTempDir() {
        File[] files = tempDir().listFiles();
        if (files == null) return;
        for (File f : files) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    private void deleteTemp() {
        if (tempFile != null && tempFile.exists()) //noinspection ResultOfMethodCallIgnored
            tempFile.delete();
    }

    private void notifyListener() {
        if (listener != null) listener.onExportUpdated(this);
    }
}
