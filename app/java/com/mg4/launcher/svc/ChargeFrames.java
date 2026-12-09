package com.mg4.launcher.svc;

import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 1.0.4: frames of the charging clips, extracted only once from the MP4s and saved as JPEGs next to the clips
 * (folder "frames/&lt;clip name&gt;/0001.jpg…", plus the "ready" file with the number of frames).
 * <p>
 * Why: in the car, playback with MediaPlayer on a TextureView stayed stuck on the first frame (black screen,
 * plug-in phase stuck, log of 15/11). With the frames ready in advance the animation is drawn by a normal
 * view, with no video decoder on screen: no black surfaces, and errors show up in the log.
 * <p>
 * Upstream 0.4.6/0.4.7: extraction uses MediaCodec into memory (YUV → JPEG); if that fails, MediaMetadataRetriever one
 * frame at a time (the "chunks" method of MediaMetadataRetriever always failed in the cars: "No frames from
 * retriever"). On a worker thread. About 290 frames per theme, ~18–20 MB in total for one color. Log "charge.frames".
 * <p>
 * Fork: frames are saved scaled down to {@link #SCALE} (1312×400 → 902×275). In the car the clip is drawn at most at
 * ~898×274 (720 dp panel, density 160), so the look does not change; during playback the 3 ARGB buffers go from
 * ~6 MB to ~2.8 MB and JPEG decoding at 30 fps is halved. (0.4.11: the old Italian-named cache folders are deleted by
 * ChargePack together with the old files/animazione folder.)
 */
public final class ChargeFrames {
    private static final String DONE = "ready", DIR = "frames";
    /** 1312×400 → 902×275: exact ratio (the height also stays an integer). */
    private static final float SCALE = 0.6875f;
    private static final int JPEG_Q = 88;
    /**
     * Upstream 0.4.7: marker in the "ready" file of the frames with the correct colors. Frames decoded with MediaCodec
     * without conversion read the "TV" colors (16-235, BT.709) of the clips as full range: background 222327 instead
     * of 15171B (visible box around the car) and greyish white.
     */
    private static final String COLOR_MARK = "colors2";

    private ChargeFrames() {}

    /** Frames folder of a clip. */
    public static File dir(File clip) {
        String n = clip.getName();
        int dot = n.lastIndexOf('.');
        return new File(new File(clip.getParentFile(), DIR), dot > 0 ? n.substring(0, dot) : n);
    }

    /** Ready frames of the clip (in order), or null if not extracted yet. */
    public static File[] frames(File clip) {
        if (clip == null) return null;
        File d = dir(clip);
        File done = new File(d, DONE);
        if (!done.isFile()) return null;
        int n;
        try {
            String[] t = new String(read(done)).trim().split("\\s+");
            // upstream 0.4.7: frames with a different marker are made again. Fork: a file with the count only comes from
            // MediaMetadataRetriever (the fork never wrote unconverted MediaCodec frames): its colors are right, kept
            if (t.length >= 2 && !COLOR_MARK.equals(t[1])) return null;
            n = Integer.parseInt(t[0]);
        } catch (Exception e) {
            return null;
        }
        if (n <= 0) return null;
        File[] out = new File[n];
        for (int i = 0; i < n; i++) {
            out[i] = new File(d, String.format(java.util.Locale.US, "%04d.jpg", i + 1));
            if (!out[i].isFile()) return null;
        }
        return out;
    }

    /** true if all clips in the list have their frames ready. */
    public static boolean ready(File... clips) {
        for (File c : clips) if (c != null && frames(c) == null) return false;
        return true;
    }

    private static final Object LOCK = new Object();

    /**
     * Extracts the frames of the clips that do not have them yet. From a worker thread (blocking). Returns null if
     * everything went fine, otherwise the reason.
     */
    public static String build(File... clips) {
        synchronized (LOCK) {
            long t0 = android.os.SystemClock.elapsedRealtime();
            int total = 0, made = 0;
            for (File c : clips) {
                if (c == null) continue;
                if (frames(c) != null) continue;
                String err = buildOne(c);
                if (err != null) {
                    Diag.put("charge.frames", "error " + c.getName() + ": " + err);
                    return err;
                }
                made++;
                File[] f = frames(c);
                total += f == null ? 0 : f.length;
            }
            if (made > 0) Diag.put("charge.frames", "ready: " + made + " clip, " + total + " frames in "
                    + (android.os.SystemClock.elapsedRealtime() - t0) / 1000 + " s · " + lastNote);
            return null;
        }
    }

    private static String buildOne(File clip) {
        File d = dir(clip);
        ChargePack.deleteTree(d);
        if (!d.mkdirs() && !d.isDirectory()) return "folder not created";
        long t0 = android.os.SystemClock.elapsedRealtime();
        // upstream 0.4.6: first MediaCodec into memory (no Surface), YUV → JPEG with YuvImage
        String codecErr;
        try {
            codecErr = buildWithCodec(clip, d);
        } catch (Throwable e) {
            codecErr = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : " " + e.getMessage());
        }
        if (codecErr == null) {
            lastNote = "MediaCodec · " + lastWritten + " frames in " + (android.os.SystemClock.elapsedRealtime() - t0) / 1000 + " s · 0 repeated · " + convNote;
            return writeDone(d, lastWritten);
        }
        ChargePack.deleteTree(d);
        if (!d.mkdirs() && !d.isDirectory()) return "folder not created";
        String err = buildWithRetriever(clip, d);
        if (err == null) lastNote = lastNote + " (MediaCodec: " + codecErr + ")";
        return err;
    }

    private static int lastWritten;
    private static String convNote = "";

    /**
     * Upstream 0.4.7: YuvImage.compressToJpeg takes the YUV values as JPEG (BT.601, full 0-255). The clips are BT.709
     * "TV" (16-235): here the NV21 values are transformed so that the JPEG gives the same RGB colors as the clip. It is
     * an exact linear transformation: Y' depends on Y, U, V of the block; U', V' only on U, V (no averaging of pixels).
     */
    static final class ColorConv {
        final int yy, yu, yv, uu, uv, vu, vv, yOff;
        final String note;

        private ColorConv(double kr, double kb, boolean limited, String note) {
            double kg = 1 - kr - kb;
            // normalized YUV → RGB
            double[][] a = {{1, 0, 2 * (1 - kr)}, {1, -2 * (1 - kb) * kb / kg, -2 * (1 - kr) * kr / kg}, {1, 2 * (1 - kb), 0}};
            double sy = limited ? 1 / 219.0 : 1 / 255.0, sc = limited ? 1 / 224.0 : 1 / 255.0;
            // RGB → JPEG YUV (full BT.601) × 255
            double[][] b = {{0.299, 0.587, 0.114}, {-0.168736, -0.331264, 0.5}, {0.5, -0.418688, -0.081312}};
            double[][] t = new double[3][3];
            for (int i = 0; i < 3; i++)
                for (int j = 0; j < 3; j++) {
                    double v = 0;
                    for (int k = 0; k < 3; k++) v += b[i][k] * a[k][j];
                    t[i][j] = v * 255 * (j == 0 ? sy : sc);
                }
            yy = (int) Math.round(t[0][0] * 1024);
            yu = (int) Math.round(t[0][1] * 1024);
            yv = (int) Math.round(t[0][2] * 1024);
            uu = (int) Math.round(t[1][1] * 1024);
            uv = (int) Math.round(t[1][2] * 1024);
            vu = (int) Math.round(t[2][1] * 1024);
            vv = (int) Math.round(t[2][2] * 1024);
            yOff = limited ? 16 : 0;
            this.note = note;
        }

        /** null if the colors are already the JPEG ones (full BT.601). With no indication: BT.709 TV, like the clips. */
        static ColorConv of(android.media.MediaFormat in, android.media.MediaFormat out) {
            int range = key(out, android.media.MediaFormat.KEY_COLOR_RANGE, key(in, android.media.MediaFormat.KEY_COLOR_RANGE, 0));
            int std = key(out, android.media.MediaFormat.KEY_COLOR_STANDARD, key(in, android.media.MediaFormat.KEY_COLOR_STANDARD, 0));
            boolean limited = range != android.media.MediaFormat.COLOR_RANGE_FULL;
            boolean bt601 = std == android.media.MediaFormat.COLOR_STANDARD_BT601_PAL || std == android.media.MediaFormat.COLOR_STANDARD_BT601_NTSC;
            if (!limited && bt601) return null;
            String n = "colors " + (bt601 ? "BT.601" : "BT.709") + (limited ? " TV" : " full") + " converted"
                    + (range == 0 && std == 0 ? " (not stated by the decoder)" : "");
            return bt601 ? new ColorConv(0.299, 0.114, limited, n) : new ColorConv(0.2126, 0.0722, limited, n);
        }

        private static int key(android.media.MediaFormat f, String k, int def) {
            try {
                return f != null && f.containsKey(k) ? f.getInteger(k) : def;
            } catch (Throwable e) {
                return def;
            }
        }

        private static byte clamp(int v) {
            return (byte) (v < 0 ? 0 : v > 255 ? 255 : v);
        }

        /** NV21 (full Y, then VU interleaved at half resolution) transformed in place. */
        void apply(byte[] nv21, int w, int h) {
            int cw = w / 2, base = w * h;
            for (int r = 0; r < h / 2; r++) {
                for (int c = 0; c < cw; c++) {
                    int ci = base + (r * cw + c) * 2;
                    int v = (nv21[ci] & 0xff) - 128, u = (nv21[ci + 1] & 0xff) - 128;
                    int cy = yu * u + yv * v;
                    for (int dy = 0; dy < 2; dy++) {
                        int yi = (2 * r + dy) * w + 2 * c;
                        nv21[yi] = clamp((yy * ((nv21[yi] & 0xff) - yOff) + cy + 512) >> 10);
                        nv21[yi + 1] = clamp((yy * ((nv21[yi + 1] & 0xff) - yOff) + cy + 512) >> 10);
                    }
                    nv21[ci] = clamp(128 + ((vu * u + vv * v + 512) >> 10));
                    nv21[ci + 1] = clamp(128 + ((uu * u + uv * v + 512) >> 10));
                }
            }
        }
    }

    private static String writeDone(File d, int written) {
        if (written <= 0) return "no frames";
        try (FileOutputStream fo = new FileOutputStream(new File(d, DONE))) {
            fo.write((written + " " + COLOR_MARK).getBytes());
            return null;
        } catch (Exception e) {
            return "ready file not written";
        }
    }

    /**
     * Fork: NV21 frame → JPEG scaled down to {@link #SCALE}. YuvImage compresses at full size (quality 100, in memory),
     * then the bitmap is scaled and saved at JPEG_Q.
     */
    private static boolean saveNv21(byte[] nv21, int w, int h, File out, java.io.ByteArrayOutputStream tmp) throws java.io.IOException {
        android.graphics.YuvImage yuv = new android.graphics.YuvImage(nv21, android.graphics.ImageFormat.NV21, w, h, null);
        int tw = Math.round(w * SCALE), th = Math.round(h * SCALE);
        if (tw <= 0 || th <= 0 || tw >= w) {
            try (FileOutputStream fo = new FileOutputStream(out)) {
                return yuv.compressToJpeg(new android.graphics.Rect(0, 0, w, h), JPEG_Q, fo);
            }
        }
        tmp.reset();
        if (!yuv.compressToJpeg(new android.graphics.Rect(0, 0, w, h), 100, tmp)) return false;
        Bitmap b = android.graphics.BitmapFactory.decodeByteArray(tmp.toByteArray(), 0, tmp.size());
        if (b == null) return false;
        Bitmap sb = Bitmap.createScaledBitmap(b, tw, th, true);
        try (FileOutputStream fo = new FileOutputStream(out)) {
            return sb.compress(Bitmap.CompressFormat.JPEG, JPEG_Q, fo);
        } finally {
            if (sb != b) sb.recycle();
            b.recycle();
        }
    }

    /** Decodes with MediaCodec in memory; null if it wrote all the frames, otherwise the reason. */
    private static String buildWithCodec(File clip, File d) throws Exception {
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        android.media.MediaCodec codec = null;
        lastWritten = 0;
        try {
            ex.setDataSource(clip.getAbsolutePath());
            int track = -1;
            android.media.MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                android.media.MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(android.media.MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("video/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (track < 0) return "no video track";
            ex.selectTrack(track);
            String mime = fmt.getString(android.media.MediaFormat.KEY_MIME);
            fmt.setInteger(android.media.MediaFormat.KEY_COLOR_FORMAT,
                    android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            codec = android.media.MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();
            android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
            ColorConv conv = null;
            boolean convSet = false;
            boolean inEos = false;
            int written = 0, idle = 0;
            byte[] nv21 = null;
            java.io.ByteArrayOutputStream tmp = new java.io.ByteArrayOutputStream(512 * 1024);
            while (true) {
                if (!inEos) {
                    int in = codec.dequeueInputBuffer(10_000);
                    if (in >= 0) {
                        java.nio.ByteBuffer buf = codec.getInputBuffer(in);
                        int n = buf == null ? -1 : ex.readSampleData(buf, 0);
                        if (n < 0) {
                            codec.queueInputBuffer(in, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inEos = true;
                        } else {
                            codec.queueInputBuffer(in, 0, n, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int out = codec.dequeueOutputBuffer(info, 10_000);
                if (out >= 0) {
                    idle = 0;
                    if (!convSet) {
                        convSet = true;
                        conv = ColorConv.of(fmt, codec.getOutputFormat());
                        convNote = conv == null ? "colors already full BT.601" : conv.note;
                    }
                    if (info.size > 0) {
                        android.media.Image img = codec.getOutputImage(out);
                        if (img == null) {
                            codec.releaseOutputBuffer(out, false);
                            return "getOutputImage null";
                        }
                        try {
                            android.graphics.Rect crop = img.getCropRect();
                            int w = crop.width() & ~1, h = crop.height() & ~1;
                            if (nv21 == null || nv21.length != w * h * 3 / 2) nv21 = new byte[w * h * 3 / 2];
                            toNv21(img, crop, w, h, nv21);
                            if (conv != null) conv.apply(nv21, w, h);
                            written++;
                            File o = new File(d, String.format(java.util.Locale.US, "%04d.jpg", written));
                            if (!saveNv21(nv21, w, h, o, tmp)) return "frame " + written + " not saved";
                        } finally {
                            img.close();
                        }
                    }
                    codec.releaseOutputBuffer(out, false);
                    if ((info.flags & android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                } else if (out == android.media.MediaCodec.INFO_TRY_AGAIN_LATER && inEos && ++idle > 300) {
                    break;   // 3 s without output after the end of the input
                }
            }
            lastWritten = written;
            // check: (almost) all the expected frames must be there
            int expected = -1;
            try {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                r.setDataSource(clip.getAbsolutePath());
                expected = parse(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT));
                r.release();
            } catch (Throwable ignored) {
            }
            if (written == 0) return "no frame decoded";
            if (expected > 0 && written < expected) return "decoded " + written + " frames of " + expected;
            return null;
        } finally {
            if (codec != null) {
                try {
                    codec.stop();
                } catch (Throwable ignored) {
                }
                codec.release();
            }
            ex.release();
        }
    }

    /** YUV_420_888 (any plane layout) → NV21 w×h from the crop rectangle. */
    private static void toNv21(android.media.Image img, android.graphics.Rect crop, int w, int h, byte[] out) {
        android.media.Image.Plane[] pl = img.getPlanes();
        // Y
        java.nio.ByteBuffer yb = pl[0].getBuffer();
        int yRow = pl[0].getRowStride(), yPix = pl[0].getPixelStride();
        int pos = 0;
        for (int r = 0; r < h; r++) {
            int base = (crop.top + r) * yRow + crop.left * yPix;
            if (yPix == 1) {
                yb.position(base);
                yb.get(out, pos, w);
                pos += w;
            } else {
                for (int c = 0; c < w; c++) out[pos++] = yb.get(base + c * yPix);
            }
        }
        // V and U interleaved (NV21 = VU)
        java.nio.ByteBuffer ub = pl[1].getBuffer(), vb = pl[2].getBuffer();
        int uRow = pl[1].getRowStride(), uPix = pl[1].getPixelStride();
        int vRow = pl[2].getRowStride(), vPix = pl[2].getPixelStride();
        int cw = w / 2, chh = h / 2, ct = crop.top / 2, cl = crop.left / 2;
        for (int r = 0; r < chh; r++) {
            for (int c = 0; c < cw; c++) {
                out[pos++] = vb.get((ct + r) * vRow + (cl + c) * vPix);
                out[pos++] = ub.get((ct + r) * uRow + (cl + c) * uPix);
            }
        }
    }

    /** Fallback method: MediaMetadataRetriever one frame at a time (by index, then by time). */
    private static String buildWithRetriever(File clip, File d) {
        long t0 = android.os.SystemClock.elapsedRealtime();
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(clip.getAbsolutePath());
            int n = parse(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT));
            if (n <= 0) {
                long ms = parse(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                n = (int) Math.round(ms * 30 / 1000.0);
            }
            if (n <= 0) return "unknown frame count";
            int written = 0, missing = 0;
            File prev = null;
            for (int idx = 0; idx < n; idx++) {
                Bitmap b = null;
                try {
                    b = r.getFrameAtIndex(idx);
                } catch (Throwable ignored) {
                }
                if (b == null) {
                    try {
                        b = r.getFrameAtTime(idx * 1_000_000L / 30 + 16_000, MediaMetadataRetriever.OPTION_CLOSEST);
                    } catch (Throwable ignored) {
                    }
                }
                written++;
                File out = new File(d, String.format(java.util.Locale.US, "%04d.jpg", written));
                if (b == null) {
                    // unreadable frame (happens near the end of the clips): repeat the previous one
                    missing++;
                    if (prev == null || !copy(prev, out)) return "frame " + written + " not read";
                    continue;
                }
                int tw = Math.round(b.getWidth() * SCALE), th = Math.round(b.getHeight() * SCALE);
                Bitmap sb = tw > 0 && th > 0 && tw < b.getWidth() ? Bitmap.createScaledBitmap(b, tw, th, true) : b;
                try (FileOutputStream fo = new FileOutputStream(out)) {
                    if (!sb.compress(Bitmap.CompressFormat.JPEG, JPEG_Q, fo)) return "frame " + written + " not saved";
                } finally {
                    if (sb != b) sb.recycle();
                    b.recycle();
                }
                prev = out;
            }
            if (missing * 10 > n) return missing + " frames of " + n + " not read";
            lastNote = "one at a time · " + written + " frames in " + (android.os.SystemClock.elapsedRealtime() - t0) / 1000
                    + " s · " + missing + " repeated";
            return writeDone(d, written);
        } catch (Throwable e) {
            return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        } finally {
            try {
                r.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String lastNote = "";

    private static boolean copy(File from, File to) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(from); FileOutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[64 * 1024];
            int k;
            while ((k = in.read(buf)) > 0) out.write(buf, 0, k);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static int parse(String s) {
        try {
            return s == null ? -1 : Integer.parseInt(s.trim());
        } catch (Exception e) {
            return -1;
        }
    }

    private static byte[] read(File f) throws java.io.IOException {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(64, f.length())];
            int n = in.read(b);
            return n <= 0 ? new byte[0] : java.util.Arrays.copyOf(b, n);
        }
    }
}
