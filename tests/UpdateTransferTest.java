package com.mg4.launcher.svc;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;

import com.mg4.launcher.svc.Updater.Release;

public final class UpdateTransferTest {
    private static int checks;
    private static void check(boolean ok, String scenario) {
        if (!ok) throw new AssertionError(scenario);
        checks++;
    }

    private static final class Reply extends HttpURLConnection {
        final String range, etag;
        final byte[] body;
        boolean closed;
        Reply(int status, String range, String etag, String body) throws IOException {
            super(new URL("https://example.invalid/test.apk"));
            responseCode = status;
            this.range = range;
            this.etag = etag;
            this.body = body.getBytes(StandardCharsets.US_ASCII);
        }
        @Override public int getResponseCode() { return responseCode; }
        @Override public String getHeaderField(String name) { return "ETag".equals(name) ? etag : range; }
        @Override public long getContentLengthLong() { return -1; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(body); }
        @Override public void disconnect() { closed = true; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}
    }

    private static Release release(String tag) {
        Release r = new Release();
        r.tag = tag;
        r.apkName = "launcher.apk";
        r.apkUrl = "https://api.github.com/repos/example/releases/assets/1";
        r.apkSize = 4096;
        return r;
    }

    private static void sources() throws Exception {
        Release r = release("0.5.9"), newer = release("v0.5.10");
        check(Updater.select(() -> r, () -> { throw new SocketTimeoutException(); }) == r, "timeout after valid manifest");
        check(Updater.select(() -> { throw new IllegalArgumentException(); }, () -> r) == r, "invalid manifest");
        check(Updater.select(() -> r, () -> newer) == newer, "newer release");
        newer.apkSize = 0;
        check(Updater.select(() -> newer, () -> r) == r, "incomplete manifest");
        try {
            Updater.select(() -> { throw new IOException(); }, () -> { throw new IOException(); });
            throw new AssertionError("both sources failed");
        } catch (IOException expected) { checks++; }
        check(Updater.sameVersion("0.5.9", "v0.5.9"), "tag prefix");
        check(!Updater.sameVersion("0.5.9-beta", "0.5.9"), "version must match");
        check(!Updater.sameVersion(null, "0.5.9"), "wrong package");
    }

    private static void interrupted(File file) throws IOException {
        Reply first = new Reply(200, null, "\"a\"", "abc");
        try {
            UpdateTransfer.fetch(file, 6, "", (offset, etag) -> first, v -> {});
            throw new AssertionError("short body accepted");
        } catch (IOException expected) {
            check(first.closed && file.length() == 3, "partial retained and connection closed");
        }
    }

    public static void main(String[] args) throws Exception {
        sources();
        check(UpdateTransfer.rangeBytes("bytes 100-199/300", 100, 300) == 100, "valid resumed range");
        for (String invalid : new String[]{null, "bytes 100-199/*", "bytes 99-199/300", "bytes 100-99/300",
                "bytes 100-199/301", "bytes 100-300/300", "bytes 100-9999999999999999999999/300"})
            check(UpdateTransfer.rangeBytes(invalid, 100, 300) == -1, "bad range");
        check(UpdateTransfer.complete416("bytes */300", 300, 300), "416 exact complete file");
        check(!UpdateTransfer.complete416("bytes */299", 299, 300), "416 short partial rejected");
        check(!UpdateTransfer.identity("v1", "url", "x", 6, "a").equals(UpdateTransfer.identity("v1", "url", "x", 6, "b")), "new checksum");
        File file = File.createTempFile("mg4-transfer", ".apk");
        try {
            interrupted(file);
            Reply tail = new Reply(206, "bytes 3-5/6", "\"a\"", "def");
            UpdateTransfer.fetch(file, 6, "", (offset, etag) -> {
                check(offset == 3 && "\"a\"".equals(etag), "resume offset and If-Range");
                return tail;
            }, v -> {});
            check(tail.closed && UpdateTransfer.matches(file, 6, "bef57ec7f53a6d40beb640a780a639c83bc29ac8a9816f1fc6c5c6dcd93c4721"), "validated body");
            Reply noValidator = new Reply(416, "bytes */6", null, "");
            Reply replacement = new Reply(200, null, "\"b\"", "abcxyz");
            UpdateTransfer.fetch(file, 6, "", (offset, etag) -> offset == 6 ? noValidator : replacement, v -> {});
            check(noValidator.closed && replacement.closed, "full stale file cannot pass 416 on size alone");
            for (Reply invalid : new Reply[]{new Reply(416, "bytes */6", null, ""),
                    new Reply(206, "bytes 3-5/6", null, "xyz"),
                    new Reply(206, "bytes 2-5/6", "\"a\"", "cdef"), new Reply(206, "bytes 3-5/6", "\"b\"", "XYZ")}) {
                UpdateTransfer.discard(file);
                interrupted(file);
                Reply entire = new Reply(200, null, "\"b\"", "abcdef");
                UpdateTransfer.fetch(file, 6, "", (offset, etag) -> offset == 3 ? invalid : entire, v -> {});
                check(invalid.closed && entire.closed && file.length() == 6, "bad resume replaced");
            }
            UpdateTransfer.discard(file);
            int[] attempts = {0};
            try {
                UpdateTransfer.fetch(file, 6, "", (offset, etag) -> {
                    attempts[0]++;
                    return new Reply(206, "bytes 2-5/6", null, "cdef");
                }, v -> {});
                throw new AssertionError("unexpected partial");
            } catch (IOException expected) { check(attempts[0] <= 2, "bounded restart"); }
            try {
                UpdateTransfer.fetch(file, 6, "bad", (offset, etag) -> new Reply(200, null, null, "abcdef"), v -> {});
                throw new AssertionError("incorrect digest");
            } catch (IOException expected) { check(!file.exists(), "corrupt file discarded"); }
        } finally {
            UpdateTransfer.discard(file);
        }
        System.out.println(checks + " update source, transfer and integrity checks passed");
    }
}
