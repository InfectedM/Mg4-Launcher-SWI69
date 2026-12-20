package com.mg4.launcher.svc;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A partial APK is usable only with the same digest or a strong HTTP validator. */
final class UpdateTransfer {
    interface Source {
        HttpURLConnection open(long offset, String validator) throws IOException;
    }

    private static final Pattern RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)", Pattern.CASE_INSENSITIVE);
    private UpdateTransfer() {}

    static long rangeBytes(String header, long requestedStart, long expectedTotal) {
        Matcher m = RANGE.matcher(header == null ? "" : header);
        if (!m.matches() || requestedStart < 0 || expectedTotal <= 0) return -1;
        try {
            long start = Long.parseLong(m.group(1)), end = Long.parseLong(m.group(2));
            if (start != requestedStart || end < start || end >= expectedTotal
                    || Long.parseLong(m.group(3)) != expectedTotal) return -1;
            return end - start + 1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static boolean complete416(String header, long localLength, long expectedTotal) {
        return expectedTotal > 0 && localLength == expectedTotal
                && ("bytes */" + localLength).equals(header);
    }

    static String identity(String tag, String url, String name, long size, String digest) {
        String id = tag + "\n" + url + "\n" + name + "\n" + size + "\n" + digest;
        return hex(sha256().digest(id.getBytes(StandardCharsets.UTF_8)));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] digest) {
        StringBuilder text = new StringBuilder(64);
        for (byte b : digest) text.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return text.toString();
    }

    static boolean matches(File file, long expected, String digest) throws IOException {
        if (expected <= 0 || !file.isFile() || file.length() != expected) return false;
        if (digest.isEmpty()) return true;
        MessageDigest sha = sha256();
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) sha.update(buf, 0, n);
        }
        return hex(sha.digest()).equalsIgnoreCase(digest);
    }

    private static String strongTag(String value) {
        return value != null && value.matches("\"[!#-~]{1,256}\"") ? value : "";
    }

    private static String validator(File meta) {
        if (meta.length() <= 0 || meta.length() > 258) return "";
        try (java.io.DataInputStream in = new java.io.DataInputStream(new FileInputStream(meta))) {
            byte[] raw = new byte[(int) meta.length()];
            in.readFully(raw);
            return strongTag(new String(raw, StandardCharsets.US_ASCII));
        } catch (IOException e) {
            return "";
        }
    }

    private static File meta(File file) {
        return new File(file.getPath() + ".etag");
    }

    static void discard(File file) throws IOException {
        for (File f : new File[]{meta(file), file}) {
            if (f.exists() && !f.delete()) throw new IOException("Cannot reset download");
        }
    }

    /** At most one restart on an incompatible range. Network errors preserve valid progress. */
    static synchronized File fetch(File part, long expected, String digest, Source source, IntConsumer progress) throws IOException {
        if (expected <= 0) throw new IOException("Missing APK size");
        for (int attempt = 0; attempt < 2; attempt++) {
            long have = part.length();
            String etag = validator(meta(part));
            if (have > expected || (digest.isEmpty() && etag.isEmpty() && have > 0)) {
                discard(part);
                have = 0;
            }
            if (have == expected && !digest.isEmpty()) {
                if (matches(part, expected, digest)) return part;
                discard(part);
                have = 0;
            }
            HttpURLConnection c = source.open(have, have > 0 ? etag : "");
            try {
                int status = c.getResponseCode();
                String range = c.getHeaderField("Content-Range");
                String responseTag = strongTag(c.getHeaderField("ETag"));
                // A matching length alone cannot identify a rebuilt APK with the same version.
                boolean changed = digest.isEmpty() ? etag.isEmpty() || !etag.equals(responseTag)
                        : !etag.isEmpty() && !responseTag.isEmpty() && !etag.equals(responseTag);
                if (status == 416 && have > 0) {
                    if (!changed && complete416(range, have, expected)) return part;
                    discard(part);
                    continue;
                }
                if (status != 200 && status != 206) throw new IOException("HTTP " + status);
                boolean resume = status == 206;
                long bytes = resume ? rangeBytes(range, have, expected) : expected;
                long length = c.getContentLengthLong();
                if (bytes <= 0 || length >= 0 && length != bytes || resume && (changed || have == 0)) {
                    discard(part);
                    if (resume && have > 0) continue;
                    throw new IOException("Incompatible range or length");
                }
                if (!resume) {
                    have = 0;
                    discard(part);
                    if (!responseTag.isEmpty()) try (OutputStream out = new FileOutputStream(meta(part))) {
                        out.write(responseTag.getBytes(StandardCharsets.US_ASCII));
                    }
                }
                long done = have, next = have;
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part, resume)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (n > bytes - (done - have)) {
                            discard(part);
                            throw new IOException("Response exceeds announced range");
                        }
                        out.write(buf, 0, n);
                        done += n;
                        if (done - next >= Math.max(1, expected / 20)) {
                            next = done;
                            progress.accept((int) (done * 100.0 / expected));
                        }
                    }
                }
                if (done - have != bytes || done != expected) throw new IOException("Incomplete APK response");
                if (matches(part, expected, digest)) return part;
                discard(part);
                if (resume) continue;
                throw new IOException("APK checksum mismatch");
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("Incompatible response after restart");
    }
}
