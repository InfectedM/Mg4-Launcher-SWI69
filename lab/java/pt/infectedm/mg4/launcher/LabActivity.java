package pt.infectedm.mg4.launcher;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class LabActivity extends Activity {
    private static final String STOCK = "com.mg4.launcher";
    private static final int MINT = 0xff67ebcc, WHITE = 0xffedf5ff, GREY = 0xffa4bbcd, PANEL = 0xff152638, BG = 0xff09131f;
    private static final int[] TABS = {R.string.signals, R.string.permissions, R.string.signatures};
    private final TextView[] tabs = new TextView[3];
    private TextView status, refresh;
    private ScrollView scroll;
    private LinearLayout content;
    private int page;
    private Snapshot snapshot;

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private TextView text(String value, int size, int color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(18), dp(10), dp(18), dp(10));
        return t;
    }

    private void panel(View v, int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(15));
        v.setBackground(bg);
    }

    private TextView button(int label, Runnable action) {
        TextView t = text(getString(label), 18, WHITE);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(58));
        t.setOnClickListener(v -> action.run());
        panel(t, PANEL);
        return t;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setPadding(dp(22), dp(10), dp(22), dp(12));
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("MG4  /  LAB", 26, MINT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title);
        header.addView(text(getString(R.string.readonly), 17, GREY), new LinearLayout.LayoutParams(0, -2, 1));
        refresh = button(R.string.refresh, this::scan);
        panel(refresh, 0xff18524f);
        header.addView(refresh);
        header.addView(button(R.string.exit_lab, this::finish));
        root.addView(header);
        LinearLayout nav = new LinearLayout(this);
        for (int i = 0; i < tabs.length; i++) {
            final int index = i;
            tabs[i] = button(TABS[i], () -> { page = index; render(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            lp.setMargins(dp(4), dp(12), dp(4), dp(10));
            nav.addView(tabs[i], lp);
        }
        root.addView(nav);
        scroll = new ScrollView(this);
        content = column();
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        status = text("", 15, GREY);
        root.addView(status);
        setContentView(root);
        scan();
    }

    private static final class Snapshot {
        final Map<String,String> vehicle = new LinkedHashMap<>();
        final List<String[]> grants = new ArrayList<>();
        final Map<String,String> certs = new LinkedHashMap<>();
        final String time = new Date().toString();
        String footer;
    }

    private void scan() {
        refresh.setEnabled(false);
        status.setText(R.string.waiting);
        snapshot = null;
        render();
        new Thread(() -> {
            Snapshot data = new Snapshot();
            try {
                inspect(data);
                new VehicleProbe(getApplicationContext(), data.vehicle).read();
            } catch (Exception e) {
                data.vehicle.put("Lab", e.getClass().getSimpleName());
            }
            try {
                File dir = getExternalFilesDir(null);
                if (dir == null) throw new java.io.IOException();
                try (FileOutputStream stream = new FileOutputStream(new File(dir, "lab.txt"))) {
                    stream.write(report(data).getBytes(StandardCharsets.UTF_8));
                }
                data.footer = getString(R.string.saved) + "  ·  lab.txt";
            } catch (Exception e) {
                data.footer = getString(R.string.failed);
            }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                snapshot = data;
                status.setText(data.footer + "     /     " + getString(R.string.note));
                refresh.setEnabled(true);
                render();
            });
        }, "lab-read").start();
    }

    private void inspect(Snapshot d) throws Exception {
        PackageManager pm = getPackageManager();
        boolean stock = false;
        for (String pkg : new String[]{getPackageName(), STOCK, "android"}) {
            try {
                PackageInfo info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
                if (pkg.equals(STOCK)) stock = true;
                StringBuilder hex = new StringBuilder();
                for (byte b : MessageDigest.getInstance("SHA-256").digest(info.signatures[0].toByteArray()))
                    hex.append(String.format(Locale.ROOT, "%02x", b & 255));
                d.certs.put(pkg + "  ·  " + info.versionName, hex.toString());
            } catch (PackageManager.NameNotFoundException e) {
                d.certs.put(pkg, getString(R.string.missing));
            }
        }
        String[] permissions = pm.getPackageInfo(getPackageName(), PackageManager.GET_PERMISSIONS).requestedPermissions;
        d.vehicle.put("Android", android.os.Build.VERSION.RELEASE + "   /   API " + android.os.Build.VERSION.SDK_INT);
        for (String perm : permissions) {
            String lab = grant(perm, getPackageName());
            String other = stock ? grant(perm, STOCK) : "—";
            d.grants.add(new String[]{perm, lab, other});
        }
        d.grants.sort((a,b) -> Boolean.compare(a[1].equals(a[2]), b[1].equals(b[2])));
    }

    private String grant(String permission, String pkg) {
        PackageManager pm = getPackageManager();
        try {
            pm.getPermissionInfo(permission, 0);
            return getString(pm.checkPermission(permission, pkg) == PackageManager.PERMISSION_GRANTED
                    ? R.string.granted : R.string.blocked);
        } catch (PackageManager.NameNotFoundException e) {
            return getString(R.string.missing);
        }
    }

    private String report(Snapshot d) {
        StringBuilder out = new StringBuilder("MG4 Launcher Lab  /  " + d.time + "\nSHA-256\n");
        d.certs.forEach((key,value) -> out.append(key + "  " + value + "\n"));
        out.append("\nPermission\tLab\t" + STOCK + "\n");
        for (String[] row : d.grants) out.append(String.join("\t", row) + "\n");
        out.append("\n");
        d.vehicle.forEach((key,value) -> out.append(key + "  " + value + "\n"));
        return out.toString();
    }

    private void render() {
        for (int i = 0; i < tabs.length; i++) {
            panel(tabs[i], i == page ? MINT : PANEL);
            tabs[i].setTextColor(i == page ? BG : WHITE);
        }
        content.removeAllViews();
        scroll.scrollTo(0, 0);
        if (snapshot == null) return;
        if (page == 1) {
            row(getString(R.string.permissions), "Lab", "MG4 Launcher");
            for (String[] g : snapshot.grants) row(g[0].substring(g[0].lastIndexOf('.') + 1), g[1], g[2]);
        } else if (page == 2) {
            content.addView(text("SHA-256", 16, GREY));
            snapshot.certs.forEach((k,v) -> {
                content.addView(text(k, 18, WHITE));
                TextView digest = text(v, 16, MINT);
                digest.setTypeface(Typeface.MONOSPACE);
                digest.setTextIsSelectable(true);
                panel(digest, PANEL);
                content.addView(digest);
            });
        } else {
            snapshot.vehicle.forEach((k,v) -> row(k, v));
        }
    }

    private void row(String... values) {
        LinearLayout line = new LinearLayout(this);
        if (content.getChildCount() % 2 == 0) panel(line, PANEL);
        for (int i = 0; i < values.length; i++) {
            int color = i == 0 ? WHITE : values[i].equals(getString(R.string.blocked)) ? 0xffffb78a
                    : values[i].equals(getString(R.string.missing)) ? GREY : MINT;
            TextView t = text(values[i], 17, color);
            t.setMinHeight(dp(48));
            line.addView(t, new LinearLayout.LayoutParams(0, -2, i == 0 && values.length == 3 ? 2 : 1));
        }
        content.addView(line);
    }
}
