package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.apps.AppCatalog;
import com.mg4.launcher.apps.IconStyler;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Car shortcuts and other launcher activities reported by Android. */
public final class AppsView extends LinearLayout {
    private final int columns;

    public interface Host {
        void closeApps();

        void openSettings();

        String navPackageHint();

        /** Container for the confirmation dialogs (1.0.4). */
        FrameLayout overlayRoot();
    }

    private final Theme t;
    private final AppCatalog catalog;
    private final Host host;
    private final Prefs prefs;
    private final float k;   // scale of the Apps screen (dimensioneApp)
    private final LinearLayout content;
    private final TextView editBtn;
    private boolean editing;
    private final Handler main = new Handler(Looper.getMainLooper());

    public AppsView(Context c, Theme theme, AppCatalog catalog, Prefs prefs, Host host) {
        super(c);
        this.t = Theme.cockpit(theme.day);
        this.catalog = catalog;
        this.host = host;
        this.prefs = prefs;
        this.k = prefs.appsScaleFactor();
        columns = 8 - prefs.appsScale();
        setOrientation(VERTICAL);
        setBackgroundColor(t.bg);
        int pad = dp(20);
        setPadding(pad, pad, pad, pad);

        LinearLayout head = Ui.row(c);
        head.setPadding(dp(6), 0, dp(6), dp(6));
        head.addView(Ui.iconButton(c, t, R.drawable.ic_chev_left, t.accent, t.chip, 60, 30, 16,
                L.s(R.string.close), v -> host.closeApps()));
        // swipe right (or press the Home key) to go back to the home
        head.addView(Ui.text(c, L.s(R.string.apps_title), 36, t.text, Ui.MEDIUM), Ui.margins(Ui.lp(-2, -2), dp(20), 0, 0, 0));
        head.addView(Ui.spacer(c));
        editBtn = Ui.text(c, L.s(R.string.edit), 19, t.text, Ui.MEDIUM);
        editBtn.setGravity(Gravity.CENTER);
        editBtn.setPadding(dp(26), 0, dp(26), 0);
        editBtn.setClickable(true);
        editBtn.setContentDescription(L.s(R.string.edit_desc));
        editBtn.setOnClickListener(v -> setEditing(!editing));
        head.addView(editBtn, Ui.margins(Ui.lp(-2, dp(60)), 0, 0, dp(12), 0));
        head.addView(Ui.iconButton(c, t, R.drawable.ic_gear, t.text, t.chip, 60, 28, 16, L.s(R.string.settings_desc),
                v -> host.openSettings()));
        addView(head);

        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(true);
        content = Ui.column(c);
        content.setPadding(0, 0, 0, dp(8));
        sv.addView(content, new FrameLayout.LayoutParams(-1, -2));
        addView(sv, Ui.margins(Ui.lpWeight(-1, 0, 1), 0, dp(4), 0, 0));
        setEditing(false);
    }

    private void setEditing(boolean on) {
        editing = on;
        editBtn.setText(L.s(on ? R.string.done : R.string.edit));
        editBtn.setTextColor(on ? t.onAccent : t.text);
        editBtn.setBackground(Ui.pressable(getContext(), on ? t.accent : t.chip, 16, t));
        reload();
    }

    /** 360 camera app: the original one (EVS / AVM / around view) or an app with "360" in its name or package. */
    static boolean isCamera360(AppCatalog.App a) {
        String p = a.packageName == null ? "" : a.packageName.toLowerCase(java.util.Locale.ROOT);
        String l = a.label == null ? "" : a.label;
        return p.contains("360") || l.contains("360") || p.equals("com.saicmotor.evs") || p.contains("aroundview") || p.endsWith(".avm");
    }

    private static String key(AppCatalog.App a) {
        return a.packageName + "/" + (a.component != null ? a.component.getClassName() : "");
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    /** Reloads the list (also called when an app is installed or removed). */
    public void reload() {
        Context c = getContext();
        content.removeAllViews();
        Set<String> hidden = prefs.hiddenApps();
        String note = editing ? L.s(R.string.edit_note) : null;
        // 0.9.5: car apps can also be hidden in Edit mode (same list as the hidden apps)
        List<AppCatalog.App> car = new ArrayList<>();
        for (AppCatalog.App a : catalog.carApps(host.navPackageHint())) {
            if (editing || !hidden.contains(key(a))) car.add(a);
        }
        // fixed shortcut to the launcher settings (the same menu as a long press on the car), always first
        List<View> carTiles = new ArrayList<>();
        carTiles.add(settingsTile(c));
        for (AppCatalog.App a : car) carTiles.add(tile(c, a, hidden, true));
        content.addView(section(c, L.s(R.string.section_car), note));
        addGrid(c, carTiles);
        List<AppCatalog.App> all = catalog.userApps();
        List<AppCatalog.App> mine = new ArrayList<>();
        for (AppCatalog.App a : all) {
            if (skipDrawerShortcut(a.label)) continue;
            if (editing || !hidden.contains(key(a))) mine.add(a);
        }
        if (!mine.isEmpty()) {
            content.addView(section(c, L.s(R.string.section_mine), null));
            List<View> mineTiles = new ArrayList<>();
            for (AppCatalog.App a : mine) mineTiles.add(tile(c, a, hidden, false));
            addGrid(c, mineTiles);
        }
    }

    // Filter exact activity labels only in the drawer, leaving other app pickers unchanged.
    private static boolean skipDrawerShortcut(String label) {
        switch (label.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "actualizar":
            case "atualizar":
            case "gerenciador de arquivos":
            case "gerenciador de arquivos +":
            case "gerenciador de arquivos+":
            case "task manager":
                return true;
            default:
                return false;
        }
    }

    private View section(Context c, String title, String note) {
        LinearLayout r = Ui.row(c);
        r.setGravity(Gravity.BOTTOM);
        TextView tv = Ui.text(c, title, 17, t.accent, Ui.MEDIUM);
        tv.setLetterSpacing(0.07f);
        r.addView(tv);
        if (note != null) r.addView(Ui.text(c, note, 18, t.sub, Ui.REGULAR), Ui.margins(Ui.lp(-2, -2), dp(12), 0, 0, 0));
        r.setPadding(dp(8), dp(12), dp(8), dp(6));
        return r;
    }

    private void addGrid(Context c, List<View> tiles) {
        int gap = dp(6);
        for (int first = 0; first < tiles.size(); first += columns) {
            LinearLayout row = Ui.row(c);
            content.addView(row, new LayoutParams(-1, dp(148 * k)));
            for (int index = first; index < first + columns; index++) {
                View item = index < tiles.size() ? tiles.get(index) : new View(c);
                row.addView(item, Ui.margins(Ui.lpWeight(0, -1, 1), gap, gap, gap, gap));
            }
        }
    }

    private LinearLayout tileBody(Context c, boolean car) {
        LinearLayout col = Ui.column(c);
        col.setGravity(Gravity.CENTER);
        if (car) {
            android.graphics.drawable.GradientDrawable surface = t.mediaBackground();
            surface.setCornerRadius(dp(18));
            col.setBackground(surface);
            col.setForeground(Ui.pressable(c, 0, 18, t));
        } else {
            col.setBackground(Ui.pressable(c, t.panel, 18, t));
        }
        return col;
    }

    private void addLabel(LinearLayout col, String name, int color) {
        TextView label = Ui.oneLine(Ui.text(getContext(), name, 19 * k, color, Ui.MEDIUM));
        label.setGravity(Gravity.CENTER);
        col.addView(label, Ui.margins(new LayoutParams(-1, -2), dp(8), dp(8), dp(8), 0));
    }

    /** "Launcher settings" shortcut: opens the same menu as a long press on the car. Cannot be hidden in Edit mode. */
    private View settingsTile(Context c) {
        LinearLayout col = tileBody(c, true);
        String name = L.s(R.string.settings_desc);
        col.setContentDescription(name);
        if (editing) {
            col.setAlpha(0.3f);
        } else {
            col.setClickable(true);
            col.setOnClickListener(v -> host.openSettings());
        }
        FrameLayout box = new FrameLayout(c);
        box.setBackground(Ui.round(t.bg, dp(18 * k)));
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setImageResource(R.drawable.ic_home);
        iv.setColorFilter(t.accent);
        box.addView(iv, new FrameLayout.LayoutParams(dp(40 * k), dp(40 * k), Gravity.CENTER));
        col.addView(box, new LayoutParams(dp(72 * k), dp(72 * k)));
        addLabel(col, name, t.text);
        return col;
    }

    /** 360 camera app: the original one and MG4 360 (com.mg4.* with "360" in its name or label). */
    private static boolean is360(AppCatalog.App app) {
        String p = app.packageName == null ? "" : app.packageName;
        if (Cam360.ORIG_PKG.equals(p)) return true;
        return p.startsWith("com.mg4.") && (p.contains("360") || String.valueOf(app.label).contains("360"));
    }

    private void askUninstall(AppCatalog.App app) {
        FrameLayout root = host.overlayRoot();
        if (root == null) return;
        String name = String.valueOf(app.label);
        Confirm.show(root, t, L.s(R.string.app_uninstall), L.f(R.string.app_uninstall_q, name), L.s(R.string.btn_cancel),
                L.s(R.string.app_uninstall), () -> com.mg4.launcher.svc.AppUninstall.uninstall(getContext(), app.packageName, ok -> {
                    android.widget.Toast.makeText(getContext(), ok ? L.f(R.string.app_uninstall_done, name)
                            : L.f(R.string.app_uninstall_failed, name), android.widget.Toast.LENGTH_LONG).show();
                    if (ok) reload();
                }));
    }

    private View tile(Context c, AppCatalog.App app, Set<String> editable, boolean car) {
        LinearLayout col = tileBody(c, car);
        col.setClickable(true);
        col.setContentDescription(app.label);
        boolean edit = editing && editable != null;
        boolean isHidden = edit && editable.contains(key(app));
        if (edit) {
            col.setOnClickListener(v -> {
                prefs.setAppHidden(key(app), !isHidden);
                reload();
            });
        } else if (editing) {
            col.setAlpha(0.3f);   // car apps always stay
            col.setClickable(false);
        } else {
            col.setOnClickListener(v -> {
                // upstream 0.6.3: from the app list too, the car Radio opens MG4 Radio when it is active
                if (com.mg4.launcher.svc.RadioApp.ORIG_PKG.equals(app.packageName)) {
                    com.mg4.launcher.svc.RadioApp.open(getContext(), () -> catalog.launch(app));
                    host.closeApps();
                    return;
                }
                if (catalog.launch(app)) host.closeApps();
            });
            // 1.0.4 (issue #26): long press → Uninstall, only for apps installed by the user
            if (com.mg4.launcher.svc.AppUninstall.allowed(c, app.packageName)) {
                col.setOnLongClickListener(v -> {
                    askUninstall(app);
                    return true;
                });
            }
        }

        FrameLayout box = new FrameLayout(c);
        int fg = car ? t.accent : t.text;
        box.setBackground(Ui.round(car ? t.bg : t.chip, dp(18 * k)));
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (isCamera360(app)) {
            // 0.4.2 (point 8c): every 360 camera app gets the "360°" label, large and readable (not confused with USB Video)
            TextView tv = Ui.text(c, "360°", 23 * k, fg, Ui.BOLD);
            tv.setGravity(Gravity.CENTER);
            box.addView(tv, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        } else if (app.iconRes != 0) {
            iv.setImageResource(app.iconRes);
            iv.setColorFilter(fg);
            box.addView(iv, new FrameLayout.LayoutParams(dp(40 * k), dp(40 * k), Gravity.CENTER));
        } else {
            box.setBackground(null);
            box.addView(iv, new FrameLayout.LayoutParams(dp(64 * k), dp(64 * k), Gravity.CENTER));
            new Thread(() -> {
                Drawable icon = catalog.originalIcon(app);
                Bitmap image = IconStyler.style(key(app), icon);
                main.post(() -> iv.setImageBitmap(image));
            }, "mg4-icon").start();
        }
        if (edit) {
            // mark in the top right: ✓ visible, × hidden
            FrameLayout badge = new FrameLayout(c);
            badge.setBackground(Ui.round(isHidden ? t.track : t.accent, dp(14)));
            ImageView bi = Ui.icon(c, isHidden ? R.drawable.ic_close : R.drawable.ic_check, isHidden ? t.text : t.onAccent, 18);
            badge.addView(bi, new FrameLayout.LayoutParams(dp(18 * k), dp(18 * k), Gravity.CENTER));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(28 * k), dp(28 * k), Gravity.TOP | Gravity.END);
            FrameLayout wrap = new FrameLayout(c);
            wrap.addView(box, new FrameLayout.LayoutParams(dp(72 * k), dp(72 * k), Gravity.CENTER));
            wrap.addView(badge, blp);
            if (isHidden) box.setAlpha(0.35f);
            col.addView(wrap, new LayoutParams(dp(88 * k), dp(80 * k)));
        } else {
            col.addView(box, new LayoutParams(dp(72 * k), dp(72 * k)));
        }
        addLabel(col, app.label, isHidden ? t.sub : t.text);
        return col;
    }
}
