package com.hexvai.videomerger;

import android.content.Context;
import android.database.Cursor;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.IOException;

/** Reads container/stream metadata without loading the video into memory. */
public final class VideoAnalyzer {

    private VideoAnalyzer() {}

    /**
     * Inspects the video. Blocking: call from a background thread.
     *
     * @throws IOException if the file cannot be read or has no decodable video track
     */
    public static VideoInfo analyze(Context context, Uri uri) throws IOException {
        VideoInfo info = new VideoInfo();
        info.uri = uri;
        readNameAndSize(context, uri, info);
        readWithRetriever(context, uri, info);
        readWithExtractor(context, uri, info);
        if (!info.hasVideo) {
            throw new IOException("The selected file has no video track.");
        }
        if (info.width <= 0 || info.height <= 0) {
            throw new IOException("Could not read the video resolution.");
        }
        return info;
    }

    private static void readNameAndSize(Context context, Uri uri, VideoInfo info) {
        Cursor c = null;
        try {
            c = context.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                    null, null, null);
            if (c != null && c.moveToFirst()) {
                int n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int s = c.getColumnIndex(OpenableColumns.SIZE);
                if (n >= 0 && !c.isNull(n)) info.displayName = c.getString(n);
                if (s >= 0 && !c.isNull(s)) info.sizeBytes = c.getLong(s);
            }
        } catch (RuntimeException ignored) {
            // Name/size are cosmetic; keep defaults.
        } finally {
            if (c != null) c.close();
        }
        if (info.displayName == null || info.displayName.isEmpty()) {
            String last = uri.getLastPathSegment();
            info.displayName = last != null ? last : "video";
        }
    }

    private static void readWithRetriever(Context context, Uri uri, VideoInfo info) throws IOException {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(context, uri);
            info.durationMs = parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            info.totalBitrate = (int) parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE));
            int rot = (int) parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            info.rotation = ((rot % 360) + 360) % 360;
            String fps = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE);
            if (fps != null) {
                try {
                    info.frameRate = Float.parseFloat(fps);
                } catch (NumberFormatException ignored) {
                    // fall back to extractor value
                }
            }
        } catch (RuntimeException e) {
            throw new IOException("Unsupported or unreadable video file.", e);
        } finally {
            try {
                r.release();
            } catch (Exception ignored) {
                // nothing to do
            }
        }
    }

    private static void readWithExtractor(Context context, Uri uri, VideoInfo info) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(context, uri, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.containsKey(MediaFormat.KEY_MIME) ? f.getString(MediaFormat.KEY_MIME) : null;
                if (mime == null) continue;
                if (mime.startsWith("video/") && !info.hasVideo) {
                    info.hasVideo = true;
                    info.videoMime = mime;
                    info.width = getInt(f, MediaFormat.KEY_WIDTH, 0);
                    info.height = getInt(f, MediaFormat.KEY_HEIGHT, 0);
                    info.videoBitrate = getInt(f, MediaFormat.KEY_BIT_RATE, 0);
                    if (info.frameRate <= 0f && f.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        try {
                            info.frameRate = f.getInteger(MediaFormat.KEY_FRAME_RATE);
                        } catch (ClassCastException e) {
                            try {
                                info.frameRate = f.getFloat(MediaFormat.KEY_FRAME_RATE);
                            } catch (RuntimeException ignored) {
                                // unknown frame rate
                            }
                        }
                    }
                    if (info.rotation == 0 && f.containsKey(MediaFormat.KEY_ROTATION)) {
                        int rot = getInt(f, MediaFormat.KEY_ROTATION, 0);
                        info.rotation = ((rot % 360) + 360) % 360;
                    }
                    if (info.durationMs <= 0 && f.containsKey(MediaFormat.KEY_DURATION)) {
                        try {
                            info.durationMs = f.getLong(MediaFormat.KEY_DURATION) / 1000L;
                        } catch (RuntimeException ignored) {
                            // keep 0
                        }
                    }
                } else if (mime.startsWith("audio/") && !info.hasAudio) {
                    info.hasAudio = true;
                    info.audioMime = mime;
                    info.audioSampleRate = getInt(f, MediaFormat.KEY_SAMPLE_RATE, 0);
                    info.audioChannels = getInt(f, MediaFormat.KEY_CHANNEL_COUNT, 0);
                }
            }
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IOException("Could not read the streams of this video.", e);
        } finally {
            ex.release();
        }
    }

    private static int getInt(MediaFormat f, String key, int def) {
        if (!f.containsKey(key)) return def;
        try {
            return f.getInteger(key);
        } catch (RuntimeException e) {
            return def;
        }
    }

    private static long parseLong(String s) {
        if (s == null) return 0;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
