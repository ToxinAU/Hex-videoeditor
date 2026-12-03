package com.hexvai.videomerger;

import android.content.Context;
import android.media.MediaCodecInfo;

import androidx.media3.common.Effect;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.effect.Presentation;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.DefaultEncoderFactory;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.Transformer;
import androidx.media3.transformer.VideoEncoderSettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Decides how two videos can be merged (stream copy vs. re-encode) and builds the
 * Media3 {@link Composition} / {@link Transformer} for that decision.
 */
public final class VideoMerger {

    private static final int MIN_BITRATE = 2_000_000;
    private static final int MAX_BITRATE = 50_000_000;

    private VideoMerger() {}

    /** Result of the compatibility inspection. */
    public static final class Plan {
        public boolean copyVideo;
        public boolean copyAudio;
        public boolean forceAudioTrack;
        public boolean outputHevc;
        public int targetWidth;   // 0 = keep native size of each clip
        public int targetHeight;
        public int videoBitrate;
        /** One-line summary for the UI, e.g. "MP4 · stream copy, no re-encoding". */
        public String summary = "";
        /** Plain-language explanation shown when exact original quality is not possible. */
        public String limitation = "";

        public boolean copiesAnything() {
            return copyVideo || copyAudio;
        }
    }

    /**
     * Inspects both videos.
     *
     * @param allowCopy false forces the re-encode path (used as fallback when stream copy fails)
     */
    public static Plan plan(VideoInfo a, VideoInfo b, boolean allowCopy) {
        Plan p = new Plan();
        List<String> reasons = new ArrayList<>();

        // ---- video ----
        boolean sameCodec = a.videoMime.equals(b.videoMime);
        boolean sameSize = a.width == b.width && a.height == b.height;
        boolean sameRotation = a.rotation == b.rotation;
        boolean sameFps = a.frameRate <= 0 || b.frameRate <= 0 || Math.abs(a.frameRate - b.frameRate) < 0.5f;
        if (!sameCodec) reasons.add("different video codecs (" + a.videoCodecLabel() + " / " + b.videoCodecLabel() + ")");
        if (!sameSize) reasons.add("different resolutions (" + a.orientedWidth() + "×" + a.orientedHeight()
                + " / " + b.orientedWidth() + "×" + b.orientedHeight() + ")");
        if (!sameRotation) reasons.add("different orientations");
        if (!sameFps) reasons.add("different frame rates");
        p.copyVideo = allowCopy && sameCodec && sameSize && sameRotation && sameFps;

        // ---- audio ----
        boolean bothAudio = a.hasAudio && b.hasAudio;
        boolean sameAudio = bothAudio && a.audioMime.equals(b.audioMime)
                && a.audioSampleRate == b.audioSampleRate && a.audioChannels == b.audioChannels;
        if (a.hasAudio != b.hasAudio) {
            reasons.add("only one video has audio (silence is added for the other)");
        } else if (bothAudio && !sameAudio) {
            reasons.add("different audio formats");
        }
        p.copyAudio = allowCopy && sameAudio;
        p.forceAudioTrack = a.hasAudio != b.hasAudio;

        // ---- re-encode parameters ----
        p.outputHevc = a.isHevc() && b.isHevc();
        long areaA = (long) a.orientedWidth() * a.orientedHeight();
        long areaB = (long) b.orientedWidth() * b.orientedHeight();
        if (!p.copyVideo && (a.orientedWidth() != b.orientedWidth() || a.orientedHeight() != b.orientedHeight())) {
            // Never upscale: use the smaller clip's frame size, the larger clip is scaled down to fit.
            VideoInfo smaller = areaA <= areaB ? a : b;
            p.targetWidth = even(smaller.orientedWidth());
            p.targetHeight = even(smaller.orientedHeight());
        }
        p.videoBitrate = pickBitrate(a, b, p.outputHevc);

        // ---- text ----
        boolean noAudio = !a.hasAudio && !b.hasAudio;
        boolean audioUntouched = p.copyAudio || noAudio;
        StringBuilder s = new StringBuilder("MP4 · ");
        if (p.copyVideo && audioUntouched) {
            s.append("Stream copy – no re-encoding, original quality kept");
        } else if (p.copyVideo) {
            s.append("Video stream copy (original quality); audio converted to AAC");
        } else {
            s.append("Re-encode ").append(p.outputHevc ? "HEVC" : "H.264").append(" at high bitrate");
        }
        p.summary = s.toString();

        if (!p.copyVideo || !audioUntouched) {
            StringBuilder l = new StringBuilder();
            if (!p.copyVideo && !audioUntouched) {
                l.append("Video and audio will be re-encoded");
            } else if (!p.copyVideo) {
                l.append("Video will be re-encoded");
            } else {
                l.append("Audio will be re-encoded");
            }
            if (!reasons.isEmpty()) {
                l.append(" because of ").append(join(reasons));
            } else if (!allowCopy) {
                l.append(" because direct stream copy was not possible for these files");
            }
            l.append(". The result is high quality but not lossless.");
            if (!p.copyVideo && p.targetWidth > 0) {
                l.append(" The larger clip is scaled down to ").append(p.targetWidth).append("×")
                        .append(p.targetHeight).append(" (nothing is upscaled), with black bars if the shapes differ.");
            }
            p.limitation = l.toString();
        }
        return p;
    }

    /** Builds the Composition for the given plan. */
    public static Composition buildComposition(VideoInfo a, VideoInfo b, Plan p) {
        List<EditedMediaItem> items = new ArrayList<>();
        for (VideoInfo info : new VideoInfo[]{a, b}) {
            EditedMediaItem.Builder eb = new EditedMediaItem.Builder(MediaItem.fromUri(info.uri));
            if (!p.copyVideo && p.targetWidth > 0) {
                Effect fit = Presentation.createForWidthAndHeight(
                        p.targetWidth, p.targetHeight, Presentation.LAYOUT_SCALE_TO_FIT);
                eb.setEffects(new Effects(
                        Collections.<AudioProcessor>emptyList(),
                        Collections.singletonList(fit)));
            }
            items.add(eb.build());
        }
        EditedMediaItemSequence sequence = new EditedMediaItemSequence(items);
        Composition.Builder cb = new Composition.Builder(Collections.singletonList(sequence))
                .setTransmuxVideo(p.copyVideo)
                .setTransmuxAudio(p.copyAudio)
                .experimentalSetForceAudioTrack(p.forceAudioTrack);
        if (!p.copyVideo) {
            cb.setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL);
        }
        return cb.build();
    }

    /** Creates a Transformer configured for the plan. Must be called on a thread with a Looper. */
    public static Transformer createTransformer(Context context, Plan p, Transformer.Listener listener) {
        Transformer.Builder tb = new Transformer.Builder(context)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(listener);
        if (!p.copyVideo) {
            VideoEncoderSettings settings = new VideoEncoderSettings.Builder()
                    .setBitrate(p.videoBitrate)
                    .setBitrateMode(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                    .build();
            tb.setVideoMimeType(p.outputHevc ? MimeTypes.VIDEO_H265 : MimeTypes.VIDEO_H264)
                    .setEncoderFactory(new DefaultEncoderFactory.Builder(context.getApplicationContext())
                            .setRequestedVideoEncoderSettings(settings)
                            .setEnableFallback(true)
                            .build());
        }
        return tb.build();
    }

    // ---------------------------------------------------------------- helpers

    private static int even(int v) {
        return Math.max(2, v & ~1);
    }

    private static int pickBitrate(VideoInfo a, VideoInfo b, boolean hevcOut) {
        long best = Math.max(estimate(a), estimate(b));
        // H.264 needs more bits than HEVC/AV1/VP9 for the same visual quality.
        if (!hevcOut && (a.isHevc() || b.isHevc() || "video/av01".equals(a.videoMime)
                || "video/av01".equals(b.videoMime) || "video/x-vnd.on2.vp9".equals(a.videoMime)
                || "video/x-vnd.on2.vp9".equals(b.videoMime))) {
            best = best * 3 / 2;
        }
        best = Math.max(MIN_BITRATE, Math.min(MAX_BITRATE, best));
        return (int) best;
    }

    private static long estimate(VideoInfo v) {
        if (v.videoBitrate > 0) return v.videoBitrate;
        if (v.totalBitrate > 0) return (long) (v.totalBitrate * 0.9);
        float fps = v.frameRate > 0 ? v.frameRate : 30f;
        return (long) (v.orientedWidth() * (double) v.orientedHeight() * fps * 0.12);
    }

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(i == parts.size() - 1 ? " and " : ", ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }
}
