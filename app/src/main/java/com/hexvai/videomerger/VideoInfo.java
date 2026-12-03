package com.hexvai.videomerger;

import android.net.Uri;

/** Immutable-ish description of one selected video, filled in by {@link VideoAnalyzer}. */
public final class VideoInfo {
    public Uri uri;
    public String displayName = "video";
    public long sizeBytes = -1;
    public long durationMs;

    // Video track
    public boolean hasVideo;
    public String videoMime = "";
    public int width;          // coded width
    public int height;         // coded height
    public int rotation;       // 0, 90, 180, 270
    public float frameRate;    // 0 = unknown
    public int videoBitrate;   // bits/s, 0 = unknown
    public int totalBitrate;   // bits/s, 0 = unknown

    // Audio track
    public boolean hasAudio;
    public String audioMime = "";
    public int audioSampleRate;
    public int audioChannels;

    /** Width as displayed (after applying rotation). */
    public int orientedWidth() {
        return (rotation == 90 || rotation == 270) ? height : width;
    }

    /** Height as displayed (after applying rotation). */
    public int orientedHeight() {
        return (rotation == 90 || rotation == 270) ? width : height;
    }

    public boolean isHevc() {
        return "video/hevc".equals(videoMime);
    }

    /** Short codec label such as "H.264", "HEVC". */
    public String videoCodecLabel() {
        switch (videoMime) {
            case "video/avc": return "H.264";
            case "video/hevc": return "HEVC";
            case "video/x-vnd.on2.vp9": return "VP9";
            case "video/av01": return "AV1";
            case "video/x-vnd.on2.vp8": return "VP8";
            case "video/mp4v-es": return "MPEG-4";
            case "video/3gpp": return "H.263";
            default: return videoMime.isEmpty() ? "?" : videoMime.replace("video/", "");
        }
    }

    public String audioCodecLabel() {
        if (!hasAudio) return "No audio";
        switch (audioMime) {
            case "audio/mp4a-latm": return "AAC";
            case "audio/mpeg": return "MP3";
            case "audio/opus": return "Opus";
            case "audio/vorbis": return "Vorbis";
            case "audio/ac3": return "AC-3";
            case "audio/eac3": return "E-AC-3";
            case "audio/3gpp": return "AMR-NB";
            case "audio/amr-wb": return "AMR-WB";
            default: return audioMime.replace("audio/", "");
        }
    }
}
