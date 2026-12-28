package com.jotapeveloper.fision;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;

/** MP3 encoder (LAME through JNI): constant bitrate with ID3v2 tags. */
public final class Mp3Encoder {
    static { System.loadLibrary("audioengine"); }

    private static final int KBPS = 320;
    private static final int CHUNK_FRAMES = 8192;
    private static final int COVER_MAX_PX = 800;
    private static final int COVER_QUALITY = 90;

    private Mp3Encoder() {}

    /** ID3 tags of one file; any field may be null. */
    public static final class Tags {
        final String title;
        final String artist;
        final byte[] coverJpeg;

        public Tags(String title, String artist, byte[] coverJpeg) {
            this.title = title;
            this.artist = artist;
            this.coverJpeg = coverJpeg;
        }
    }

    /** Encodes interleaved float PCM (mono or stereo). */
    public static void encode(File outFile, float[] samples, int sampleRate, int channels, Tags tags,
                              AacEncoder.ProgressSink progress,
                              AacEncoder.CancelToken cancel) throws IOException {
        outFile.getParentFile().mkdirs();
        int frames = samples.length / channels;
        long handle = nativeOpen(outFile.getAbsolutePath(), sampleRate, channels, KBPS, frames,
                tags.title, tags.artist, tags.coverJpeg);
        if (handle == 0) throw new IOException("MP3 encoder init failed");
        try {
            int lastPct = -1;
            for (int f = 0; f < frames; f += CHUNK_FRAMES) {
                if (cancel.isCancelled()) throw new IOException("Cancelled");
                int n = Math.min(CHUNK_FRAMES, frames - f);
                if (!nativeWrite(handle, samples, f * channels, n * channels, n)) {
                    throw new IOException("MP3 write failed");
                }
                int pct = (int) ((f + (long) n) * 100 / frames);
                if (pct != lastPct) {
                    lastPct = pct;
                    progress.onProgress(pct);
                }
            }
            if (!nativeFinish(handle)) throw new IOException("MP3 write failed");
        } finally {
            nativeClose(handle);
        }
    }

    /** Cover for the tag: JPEG with the long side capped. Null when unreadable. */
    static byte[] coverJpeg(String path) {
        if (path == null) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, opts);
        int longSide = Math.max(opts.outWidth, opts.outHeight);
        if (longSide <= 0) return null;
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = Math.max(1, Integer.highestOneBit(longSide / COVER_MAX_PX));
        Bitmap bmp = BitmapFactory.decodeFile(path, opts);
        if (bmp == null) return null;
        float scale = COVER_MAX_PX / (float) Math.max(bmp.getWidth(), bmp.getHeight());
        if (scale < 1f) {
            bmp = Bitmap.createScaledBitmap(bmp,
                    Math.max(1, Math.round(bmp.getWidth() * scale)),
                    Math.max(1, Math.round(bmp.getHeight() * scale)), true);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        return bmp.compress(Bitmap.CompressFormat.JPEG, COVER_QUALITY, out) ? out.toByteArray() : null;
    }

    private static native long nativeOpen(String path, int sampleRate, int channels, int kbps,
                                          int totalFrames, String title, String artist, byte[] cover);
    private static native boolean nativeWrite(long handle, float[] pcm, int offset, int samples, int frames);
    private static native boolean nativeFinish(long handle);
    private static native void nativeClose(long handle);
}
