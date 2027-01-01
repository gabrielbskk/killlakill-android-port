package org.nx2a;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The port's front end: checks the game data pack in the app's files folder, imports a data-pack
 * .zip with the system picker, imports Vulkan driver .so files into the app's private files
 * folder, writes the chosen driver to env.txt (DM_VK_DRIVER / DM_VK_DRIVER_DIR) and starts
 * GameActivity (NativeActivity: dmhost).
 */
public class LauncherActivity extends Activity {
    private static final String TAG = "nx2a-launcher";
    private static final int REQ_ZIP = 1001;
    private static final int REQ_DRIVER = 1002;

    private static final int BG = Color.parseColor("#0B0E13");
    private static final int CARD = Color.parseColor("#141A22");
    private static final int CARD_EDGE = Color.parseColor("#222B38");
    private static final int FG = Color.parseColor("#F2F5FA");
    private static final int MUTED = Color.parseColor("#8A94A6");
    private static final int ACCENT = Color.parseColor("#FF3B5C");
    private static final int ACCENT_DIM = Color.parseColor("#B32A42");
    private static final int BUTTON_BG = Color.parseColor("#1E2734");

    private static final String[] KNOWN_ROOTS = {
            "RomFS", "mods", "shaders.dmsv", "nx2a-data.json", "env.txt", "romfs.lst", "saves",
            "aoc", "sysdata", "RomFSmods", "standard.ttf", "nintendo_ext.ttf", "vk_pipelines.bin",
            "vk_pipeline_cache.bin"
    };

    /** Title ID that this launcher and its data pack must share. */
    private static final String GAME_TITLE_ID = "0100A3F00C536000";

    /**
     * Reads nx2a-data.json "title_id" straight from the archive's central directory (no extraction).
     * Returns "" when the archive has no nx2a-data.json, or null when the archive cannot be inspected.
     */
    private static String peekTitleIdFromChannel(FileChannel ch) {
        try {
            long size = ch.size();
            if (size < 22) return null;
            int tailLen = (int) Math.min(size, 65536 + 22);
            byte[] tail = new byte[tailLen];
            readFully(ch, size - tailLen, ByteBuffer.wrap(tail));
            int eocd = -1;
            for (int i = tailLen - 22; i >= 0; i--) {
                if (tail[i] == 0x50 && tail[i + 1] == 0x4b && tail[i + 2] == 0x05 && tail[i + 3] == 0x06
                        && i + 22 + le16(tail, i + 20) == tailLen) { eocd = i; break; }
            }
            if (eocd < 0) return null;
            long entries = le16(tail, eocd + 10);
            long cdSize = le32(tail, eocd + 12);
            long cdOff = le32(tail, eocd + 16);
            if (entries == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOff == 0xFFFFFFFFL) {
                if (eocd < 20) return null;
                int loc = eocd - 20;
                if (!(tail[loc] == 0x50 && tail[loc + 1] == 0x4b && tail[loc + 2] == 0x06 && tail[loc + 3] == 0x07)) return null;
                long zOff = le64(tail, loc + 8);
                byte[] z = new byte[56];
                readFully(ch, zOff, ByteBuffer.wrap(z));
                if (!(z[0] == 0x50 && z[1] == 0x4b && z[2] == 0x06 && z[3] == 0x06)) return null;
                entries = le64(z, 32);
                cdSize = le64(z, 40);
                cdOff = le64(z, 48);
            }
            if (cdOff <= 0 || cdSize <= 0 || cdSize > (64L << 20) || cdOff + cdSize > size) return null;
            byte[] cd = new byte[(int) cdSize];
            readFully(ch, cdOff, ByteBuffer.wrap(cd));
            int p = 0;
            for (long k = 0; k < entries && p + 46 <= cd.length; k++) {
                if (!(cd[p] == 0x50 && cd[p + 1] == 0x4b && cd[p + 2] == 0x01 && cd[p + 3] == 0x02)) return null;
                int method = le16(cd, p + 10);
                long compSize = le32(cd, p + 20);
                long uncompSize = le32(cd, p + 24);
                int nameLen = le16(cd, p + 28);
                int extraLen = le16(cd, p + 30);
                int commentLen = le16(cd, p + 32);
                long locOff = le32(cd, p + 42);
                if (p + 46 + nameLen + extraLen + commentLen > cd.length) return null;
                String name = new String(cd, p + 46, nameLen, StandardCharsets.UTF_8);
                int ex = p + 46 + nameLen, exEnd = ex + extraLen;
                while (ex + 4 <= exEnd) {
                    int hid = le16(cd, ex), hsz = le16(cd, ex + 2);
                    if (hid == 0x0001) {
                        int q = ex + 4, qEnd = Math.min(ex + 4 + hsz, exEnd);
                        if (uncompSize == 0xFFFFFFFFL && q + 8 <= qEnd) { uncompSize = le64(cd, q); q += 8; }
                        if (compSize == 0xFFFFFFFFL && q + 8 <= qEnd) { compSize = le64(cd, q); q += 8; }
                        if (locOff == 0xFFFFFFFFL && q + 8 <= qEnd) { locOff = le64(cd, q); }
                    }
                    ex += 4 + hsz;
                }
                if (name.equals("nx2a-data.json") || name.endsWith("/nx2a-data.json"))
                    return readZipEntryText(ch, locOff, method, compSize, uncompSize);
                p += 46 + nameLen + extraLen + commentLen;
            }
            return "";
        } catch (Exception e) {
            Log.w(TAG, "title peek failed", e);
            return null;
        }
    }

    private static String readZipEntryText(FileChannel ch, long locOff, int method, long compSize, long uncompSize) {
        try {
            if (uncompSize <= 0 || uncompSize > (1 << 20) || compSize <= 0 || compSize > (1 << 20)) return null;
            byte[] h = new byte[30];
            readFully(ch, locOff, ByteBuffer.wrap(h));
            if (!(h[0] == 0x50 && h[1] == 0x4b && h[2] == 0x03 && h[3] == 0x04)) return null;
            long dataOff = locOff + 30 + le16(h, 26) + le16(h, 28);
            if (dataOff + compSize > ch.size()) return null;
            byte[] comp = new byte[(int) compSize];
            readFully(ch, dataOff, ByteBuffer.wrap(comp));
            byte[] data;
            if (method == 0) {
                data = comp;
            } else if (method == 8) {
                data = new byte[(int) uncompSize];
                Inflater inf = new Inflater(true);
                try {
                    inf.setInput(comp);
                    int n = 0;
                    while (n < data.length) {
                        int r = inf.inflate(data, n, data.length - n);
                        if (r == 0) break;
                        n += r;
                    }
                    if (n != data.length) return null;
                } catch (DataFormatException e) {
                    return null;
                } finally {
                    inf.end();
                }
            } else {
                return null;
            }
            JSONObject j = new JSONObject(new String(data, StandardCharsets.UTF_8));
            return j.optString("title_id", "");
        } catch (Exception e) {
            return null;
        }
    }

    private static void readFully(FileChannel ch, long pos, ByteBuffer buf) throws IOException {
        ch.position(pos);
        while (buf.hasRemaining()) {
            if (ch.read(buf) < 0) throw new IOException("Unexpected end of archive");
        }
    }

    private static int le16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static long le32(byte[] b, int o) {
        return (le16(b, o) & 0xFFFFL) | ((long) le16(b, o + 2) << 16);
    }

    private static long le64(byte[] b, int o) {
        return le32(b, o) | (le32(b, o + 4) << 32);
    }

    /** Returns the data pack's title_id ("" if absent, null if unreadable). */
    private String peekZipTitleId(Uri uri) {
        ParcelFileDescriptor pfd = null;
        try {
            pfd = getContentResolver().openFileDescriptor(uri, "r");
            if (pfd != null) {
                ParcelFileDescriptor.AutoCloseInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                pfd = null;
                try {
                    FileChannel ch = in.getChannel();
                    if (ch != null && ch.size() > 22) {
                        String t = peekTitleIdFromChannel(ch);
                        if (t != null) return t;
                    }
                } finally {
                    try { in.close(); } catch (IOException ignored) {}
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "title peek via descriptor failed", e);
        } finally {
            if (pfd != null) try { pfd.close(); } catch (Exception ignored) {}
        }
        // Fallback for streams that are not seekable: read-only pass over the entries.
        InputStream raw = null;
        try {
            raw = getContentResolver().openInputStream(uri);
            if (raw == null) return null;
            ZipInputStream zis = new ZipInputStream(new BufferedInputStream(raw, 1 << 20), StandardCharsets.UTF_8);
            byte[] buf = new byte[64 * 1024];
            try {
                ZipEntry e;
                while ((e = zis.getNextEntry()) != null) {
                    String n = e.getName();
                    if (n != null && (n.equals("nx2a-data.json") || n.endsWith("/nx2a-data.json"))) {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        int got;
                        while ((got = zis.read(buf)) > 0) {
                            bos.write(buf, 0, got);
                            if (bos.size() > (1 << 20)) return null;
                        }
                        return new JSONObject(bos.toString("UTF-8")).optString("title_id", "");
                    }
                    while (zis.read(buf) > 0) { }
                }
            } finally {
                try { zis.close(); } catch (IOException ignored) {}
            }
            return "";
        } catch (Exception e) {
            Log.w(TAG, "title peek via stream failed", e);
            return null;
        } finally {
            if (raw != null) try { raw.close(); } catch (IOException ignored) {}
        }
    }

    private File externalDir;
    private File driversDir;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean cancelImport;

    private TextView dataStatus;
    private TextView driverStatus;
    private RadioGroup driverGroup;
    private Button playButton;
    private boolean dataReady;
    private boolean updatingDrivers;

    private AlertDialog progressDialog;
    private TextView progressTitle;
    private TextView progressStatus;
    private ProgressBar progressBar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(android.R.style.Theme_Material_NoActionBar);
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);
        externalDir = getExternalFilesDir(null);
        driversDir = new File(getFilesDir(), "drivers");
        buildUi();
        refreshDataStatus();
        refreshDrivers();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDataStatus();
        refreshDrivers();
    }

    @Override
    protected void onDestroy() {
        cancelImport = true;
        io.shutdownNow();
        dismissProgress();
        super.onDestroy();
    }

    // ---------------- UI ----------------

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private TextView text(String value, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(dp(2), 1f);
        return t;
    }

    private TextView sectionLabel(String value) {
        TextView t = text(value, 12, ACCENT, true);
        t.setLetterSpacing(0.14f);
        return t;
    }

    private LinearLayout card() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(18);
        box.setPadding(p, p, p, p);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), CARD_EDGE);
        box.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(18);
        box.setLayoutParams(lp);
        return box;
    }

    private Button button(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight(dp(50));
        b.setPadding(dp(18), dp(12), dp(18), dp(12));
        b.setStateListAnimator(null);
        styleButton(b, primary ? ACCENT : BUTTON_BG, primary ? Color.WHITE : FG);
        return b;
    }

    private void styleButton(Button b, int background, int foreground) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(background);
        bg.setCornerRadius(dp(12));
        b.setBackground(bg);
        b.setTextColor(foreground);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, dp(26), pad, dp(28));
        scroll.addView(root);

        // Header
        TextView title = text("KILL LA KILL IF", 30, FG, true);
        title.setLetterSpacing(0.12f);
        root.addView(title);
        TextView subtitle = text("Android port launcher  ·  nx2android", 14, MUTED, false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(2);
        subtitle.setLayoutParams(subLp);
        root.addView(subtitle);

        // Game data card
        LinearLayout dataCard = card();
        dataCard.addView(sectionLabel("GAME DATA"));
        dataStatus = text("Checking…", 14, FG, false);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(10);
        dataStatus.setLayoutParams(stLp);
        dataCard.addView(dataStatus);

        Button importZip = button("IMPORT DATA (.zip)", false);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        b1.topMargin = dp(14);
        importZip.setLayoutParams(b1);
        importZip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickZip(); }
        });
        dataCard.addView(importZip);

        TextView dataHint = text("Import a data pack .zip containing RomFS/, mods/ and shaders.dmsv. It is extracted into this app's files folder (a single top-level folder inside the zip is stripped).", 12, MUTED, false);
        LinearLayout.LayoutParams h1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        h1.topMargin = dp(10);
        dataHint.setLayoutParams(h1);
        dataCard.addView(dataHint);
        root.addView(dataCard);

        // Driver card
        LinearLayout drvCard = card();
        drvCard.addView(sectionLabel("VULKAN DRIVER"));
        driverStatus = text("", 14, FG, false);
        LinearLayout.LayoutParams dst = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dst.topMargin = dp(10);
        driverStatus.setLayoutParams(dst);
        drvCard.addView(driverStatus);

        driverGroup = new RadioGroup(this);
        driverGroup.setOrientation(RadioGroup.VERTICAL);
        LinearLayout.LayoutParams dg = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dg.topMargin = dp(8);
        driverGroup.setLayoutParams(dg);
        drvCard.addView(driverGroup);

        Button importDriver = button("IMPORT DRIVER (.so)", false);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        b2.topMargin = dp(12);
        importDriver.setLayoutParams(b2);
        importDriver.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickDriver(); }
        });
        drvCard.addView(importDriver);

        TextView drvHint = text("System keeps the stock Adreno driver. A custom driver is loaded through libadrenotools and must offer a Vulkan 1.3 GPU (for example Mesa Turnip, libvulkan_freedreno.so). Imported drivers are stored in the app's private files and written to env.txt.", 12, MUTED, false);
        LinearLayout.LayoutParams h2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        h2.topMargin = dp(10);
        drvHint.setLayoutParams(h2);
        drvCard.addView(drvHint);
        root.addView(drvCard);

        // Play
        playButton = button("PLAY", true);
        LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pb.topMargin = dp(24);
        playButton.setLayoutParams(pb);
        playButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchGame(); }
        });
        root.addView(playButton);

        // Footer
        String where = externalDir == null ? "files folder unavailable" : externalDir.getAbsolutePath();
        TextView footer = text("Game files: " + where + "\nDrivers: " + driversDir.getAbsolutePath(), 11, Color.parseColor("#5E6A7C"), false);
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fl.topMargin = dp(18);
        footer.setLayoutParams(fl);
        root.addView(footer);

        setContentView(scroll);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    // ---------------- Game data ----------------

    private void refreshDataStatus() {
        if (dataStatus == null) return;
        if (externalDir == null) {
            dataReady = false;
            dataStatus.setText("External files folder is unavailable.");
            dataStatus.setTextColor(ACCENT);
            updatePlayButton();
            return;
        }
        List<String> missing = new ArrayList<>();
        File romfs = new File(externalDir, "RomFS");
        String[] romfsList = romfs.list();
        if (!romfs.isDirectory() || romfsList == null || romfsList.length == 0) missing.add("RomFS/");
        File mods = new File(externalDir, "mods");
        String[] modsList = mods.list();
        if (!mods.isDirectory() || modsList == null || modsList.length == 0) missing.add("mods/");
        if (!new File(externalDir, "shaders.dmsv").isFile()) missing.add("shaders.dmsv");

        dataReady = missing.isEmpty();
        if (dataReady) {
            String details = "";
            try {
                File infoFile = new File(externalDir, "nx2a-data.json");
                if (infoFile.isFile()) {
                    JSONObject j = new JSONObject(readText(infoFile));
                    String tid = j.optString("title_id", "");
                    if (!tid.isEmpty() && !tid.equalsIgnoreCase(GAME_TITLE_ID)) {
                        dataStatus.setText("Game data in this folder belongs to another game (" + tid + ").\nExpected " + GAME_TITLE_ID + ". Import the .zip built for this game.");
                        dataStatus.setTextColor(ACCENT);
                        dataReady = false;
                        updatePlayButton();
                        return;
                    }
                    String name = j.optString("name", "");
                    String version = j.optString("version", "");
                    long files = j.optLong("files", 0);
                    long bytes = j.optLong("bytes", 0);
                    List<String> bits = new ArrayList<>();
                    if (!name.isEmpty()) bits.add(name + (version.isEmpty() ? "" : " " + version));
                    if (files > 0) bits.add(String.format(Locale.US, "%,d files", files));
                    if (bytes > 0) bits.add(human(bytes));
                    if (!bits.isEmpty()) details = "\n" + TextUtils.join(" · ", bits);
                }
            } catch (Exception e) {
                Log.w(TAG, "nx2a-data.json unreadable", e);
            }
            dataStatus.setText("Game data found and ready." + details);
            dataStatus.setTextColor(FG);
        } else {
            dataStatus.setText("Game data missing: " + TextUtils.join(", ", missing) + "\nImport the game data .zip to continue.");
            dataStatus.setTextColor(ACCENT);
        }
        updatePlayButton();
    }

    private void updatePlayButton() {
        if (playButton == null) return;
        playButton.setEnabled(dataReady);
        playButton.setAlpha(dataReady ? 1f : 0.45f);
        styleButton(playButton, dataReady ? ACCENT : ACCENT_DIM, Color.WHITE);
    }

    private void pickZip() {
        if (externalDir == null) { toast("External files folder is unavailable"); return; }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/zip", "application/x-zip-compressed", "application/octet-stream"
        });
        try {
            startActivityForResult(i, REQ_ZIP);
        } catch (Exception e) {
            toast("No file picker available: " + e.getMessage());
        }
    }

    private void startImport(Uri uri) {
        externalDir.mkdirs();
        cancelImport = false;
        final File destDir = externalDir;
        showProgress("Importing game data", "Opening archive…");
        io.execute(new Runnable() {
            @Override public void run() {
                importZipInBackground(uri, destDir);
            }
        });
    }

    private static final class ImportOutcome {
        boolean cancelled;
        int files;
        int skipped;
        long bytes;
        long elapsedMs;
        String error;
    }

    private void importZipInBackground(final Uri uri, final File destDir) {
        final ImportOutcome out = new ImportOutcome();
        long started = SystemClock.uptimeMillis();
        String currentName = "";
        CountingInputStream counter = null;
        try {
            String archiveTitle = peekZipTitleId(uri);
            if (archiveTitle != null && !archiveTitle.isEmpty() && !archiveTitle.equalsIgnoreCase(GAME_TITLE_ID)) {
                throw new IOException("Wrong game data pack: this .zip contains " + archiveTitle
                        + ", but this launcher is for " + GAME_TITLE_ID + ".\nImport the .zip built for this game.");
            }
            final String destCanonical = destDir.getCanonicalPath();
            if (!destDir.isDirectory() && !destDir.mkdirs()) throw new IOException("Cannot create " + destDir);
            Meta meta = queryMeta(uri);
            long total = meta.size;
            if (progressBar != null && total <= 0) {
                ui.post(new Runnable() { @Override public void run() {
                    if (progressBar != null) progressBar.setIndeterminate(true);
                }});
            }
            InputStream raw = getContentResolver().openInputStream(uri);
            if (raw == null) throw new IOException("Cannot open the selected file");
            counter = new CountingInputStream(new BufferedInputStream(raw, 1 << 20));
            ZipInputStream zis = new ZipInputStream(counter, StandardCharsets.UTF_8);
            byte[] buf = new byte[256 * 1024];
            String prefix = null;
            long lastProgress = 0;
            int entries = 0;
            try {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    if (cancelImport) throw new IOException("Cancelled");
                    String rawName = entry.getName();
                    if (rawName == null || rawName.isEmpty()) continue;
                    rawName = rawName.replace('\\', '/');
                    if (isJunk(rawName)) { out.skipped++; continue; }
                    if (prefix == null) {
                        int slash = rawName.indexOf('/');
                        if (slash > 0) {
                            String first = rawName.substring(0, slash);
                            prefix = knownRoot(first) ? "" : first + "/";
                        } else {
                            prefix = "";
                        }
                    }
                    String name = rawName;
                    if (!prefix.isEmpty() && name.startsWith(prefix)) name = name.substring(prefix.length());
                    name = stripLeadingSlashes(name);
                    if (name.isEmpty()) continue;
                    File target = new File(destDir, name);
                    String targetPath = target.getCanonicalPath();
                    if (!targetPath.equals(destCanonical) && !targetPath.startsWith(destCanonical + File.separator)) {
                        out.skipped++;
                        continue;
                    }
                    if (entry.isDirectory() || name.endsWith("/")) {
                        if (!target.isDirectory() && !target.mkdirs()) throw new IOException("Cannot create folder " + name);
                        continue;
                    }
                    File parent = target.getParentFile();
                    if (parent != null && !parent.isDirectory() && !parent.mkdirs())
                        throw new IOException("Cannot create folder " + parent);
                    File tmp = new File(target.getPath() + ".importing");
                    FileOutputStream fos = null;
                    boolean ok = false;
                    try {
                        fos = new FileOutputStream(tmp);
                        int n;
                        while ((n = zis.read(buf)) > 0) {
                            if (cancelImport) throw new IOException("Cancelled");
                            fos.write(buf, 0, n);
                            out.bytes += n;
                            entries++;
                            long now = SystemClock.uptimeMillis();
                            if (now - lastProgress >= 120) {
                                lastProgress = now;
                                final String label = name;
                                final long read = counter.count;
                                final long written = out.bytes;
                                final int count = out.files;
                                ui.post(new Runnable() { @Override public void run() {
                                    updateProgress(total, read, count, label, written);
                                }});
                            }
                        }
                        fos.close();
                        fos = null;
                        if (!tmp.renameTo(target)) {
                            if (target.exists() && !target.delete()) throw new IOException("Cannot replace " + name);
                            if (!tmp.renameTo(target)) throw new IOException("Cannot write " + name);
                        }
                        ok = true;
                    } finally {
                        if (fos != null) try { fos.close(); } catch (IOException ignored) {}
                        if (!ok) //noinspection ResultOfMethodCallIgnored
                            tmp.delete();
                    }
                    out.files++;
                    currentName = name;
                    if (counter.count > lastProgress || out.files % 8 == 0) {
                        lastProgress = SystemClock.uptimeMillis();
                        final long read = counter.count;
                        final long written = out.bytes;
                        final int count = out.files;
                        final String label = currentName;
                        ui.post(new Runnable() { @Override public void run() {
                            updateProgress(total, read, count, label, written);
                        }});
                    }
                    zis.closeEntry();
                }
            } finally {
                try { zis.close(); } catch (IOException ignored) {}
            }
            if (out.files == 0 && out.skipped > 0)
                throw new IOException("The archive had no usable files");
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.toString() : e.getMessage();
            if ("Cancelled".equals(msg) || cancelImport) {
                out.cancelled = true;
            } else {
                if (counter != null && !msg.startsWith("Wrong game data pack"))
                    msg = msg + "\n\n(stopped after " + out.files + " files, " + human(counter.count)
                            + " read" + (currentName.isEmpty() ? "" : ", at " + currentName) + ")";
                out.error = msg;
                Log.w(TAG, "zip import failed", e);
            }
        }
        out.elapsedMs = SystemClock.uptimeMillis() - started;
        final ImportOutcome result = out;
        ui.post(new Runnable() {
            @Override public void run() {
                dismissProgress();
                if (result.error != null) {
                    new AlertDialog.Builder(LauncherActivity.this)
                            .setTitle("Import failed")
                            .setMessage(result.error)
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                } else if (result.cancelled) {
                    new AlertDialog.Builder(LauncherActivity.this)
                            .setTitle("Import cancelled")
                            .setMessage("Stopped after " + result.files + " files. Partial data may remain; import again to complete.")
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                } else {
                    refreshDataStatus();
                    StringBuilder msg = new StringBuilder();
                    msg.append("Extracted ").append(result.files).append(" files (")
                            .append(human(result.bytes)).append(") in ")
                            .append(humanTime(result.elapsedMs)).append('.');
                    if (result.skipped > 0) msg.append("\nSkipped ").append(result.skipped).append(" archive entries.");
                    if (!dataReady) msg.append("\n\nSome required data is still missing — check that this is the complete data pack for this port.");
                    new AlertDialog.Builder(LauncherActivity.this)
                            .setTitle("Import complete")
                            .setMessage(msg.toString())
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                }
            }
        });
    }

    private static String stripLeadingSlashes(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == '/' || s.charAt(i) == '\\')) i++;
        return s.substring(i);
    }

    private static boolean knownRoot(String name) {
        for (String k : KNOWN_ROOTS) if (k.equals(name)) return true;
        return false;
    }

    private static boolean isJunk(String name) {
        if (name.startsWith("__MACOSX/") || name.contains("/__MACOSX/")) return true;
        int slash = name.lastIndexOf('/');
        String base = slash >= 0 ? name.substring(slash + 1) : name;
        return base.startsWith("._") || base.equals(".DS_Store") || base.equals("Thumbs.db");
    }

    // ---------------- Drivers ----------------

    private File envFile() {
        return new File(externalDir, "env.txt");
    }

    private void refreshDrivers() {
        if (driverGroup == null) return;
        updatingDrivers = true;
        driverGroup.setOnCheckedChangeListener(null);
        driverGroup.removeAllViews();

        List<String> env = readEnv();
        String envDriver = envValue(env, "DM_VK_DRIVER");
        String envDir = envValue(env, "DM_VK_DRIVER_DIR");
        String driversPath = driversDir.getAbsolutePath();
        String expectedDir = driversPath.endsWith("/") ? driversPath : driversPath + "/";

        File[] files = driversDir.listFiles();
        List<File> drivers = new ArrayList<>();
        if (files != null) {
            for (File f : files) {
                if (isDriverFile(f)) drivers.add(f);
            }
        }
        Collections.sort(drivers, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
        });

        boolean customFound = false;
        String selectedName = null;
        if (!envDriver.isEmpty() && (envDir.equals(expectedDir) || envDir.equals(driversPath))) {
            for (File f : drivers) if (f.getName().equals(envDriver)) { customFound = true; selectedName = envDriver; break; }
        }

        int checkedId = View.NO_ID;
        // System option
        RadioButton system = makeDriverRadio("System driver (default)", "Stock Android Vulkan driver", false, false);
        system.setId(View.generateViewId());
        system.setTag("");
        driverGroup.addView(system);
        if (!customFound) checkedId = system.getId();

        for (final File f : drivers) {
            RadioButton rb = makeDriverRadio(f.getName(), human(f.length()) + "  ·  private files  ·  long-press to delete", true, false);
            rb.setId(View.generateViewId());
            rb.setTag(f.getName());
            rb.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    confirmDeleteDriver(f);
                    return true;
                }
            });
            driverGroup.addView(rb);
            if (f.getName().equals(selectedName)) checkedId = rb.getId();
        }

        if (checkedId != View.NO_ID) driverGroup.check(checkedId);

        if (selectedName != null) {
            driverStatus.setText("Active: custom driver — " + selectedName);
            driverStatus.setTextColor(ACCENT);
        } else {
            driverStatus.setText("Active: system Vulkan driver");
            driverStatus.setTextColor(MUTED);
            if (!envDriver.isEmpty() && !customFound) {
                // The chosen driver file is gone: fall back cleanly to the system driver.
                writeEnv("", "");
            }
        }

        driverGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (updatingDrivers) return;
                View v = group.findViewById(checkedId);
                if (v == null) return;
                Object tag = v.getTag();
                String name = tag == null ? "" : tag.toString();
                if (name.isEmpty()) {
                    writeEnv("", "");
                } else {
                    String dir = driversDir.getAbsolutePath();
                    if (!dir.endsWith("/")) dir += "/";
                    writeEnv(name, dir);
                }
                refreshDriverStatusOnly();
            }
        });
        updatingDrivers = false;
    }

    private void refreshDriverStatusOnly() {
        List<String> env = readEnv();
        String d = envValue(env, "DM_VK_DRIVER");
        if (d.isEmpty()) {
            driverStatus.setText("Active: system Vulkan driver");
            driverStatus.setTextColor(MUTED);
        } else {
            driverStatus.setText("Active: custom driver — " + d);
            driverStatus.setTextColor(ACCENT);
        }
    }

    private RadioButton makeDriverRadio(String title, String subtitle, boolean removable, boolean dummy) {
        final RadioButton rb = new RadioButton(this);
        rb.setText(title + "\n" + subtitle);
        rb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        rb.setTextColor(FG);
        rb.setLineSpacing(dp(2), 1f);
        rb.setButtonTintList(new ColorStateList(
                new int[][]{ {android.R.attr.state_checked}, {-android.R.attr.state_checked} },
                new int[]{ ACCENT, MUTED }));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        rb.setLayoutParams(lp);
        rb.setPadding(dp(4), dp(8), dp(4), dp(8));
        return rb;
    }

    private void pickDriver() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream", "application/x-sharedlib", "*/*"});
        try {
            startActivityForResult(i, REQ_DRIVER);
        } catch (Exception e) {
            toast("No file picker available: " + e.getMessage());
        }
    }

    private void importDriver(final Uri uri) {
        final Meta meta = queryMeta(uri);
        if (!driversDir.isDirectory() && !driversDir.mkdirs()) {
            toast("Cannot create drivers folder");
            return;
        }
        showProgress("Importing driver", "Reading " + (meta.name == null ? "driver" : meta.name) + "…");
        io.execute(new Runnable() {
            @Override public void run() {
                String message = null;
                String imported = null;
                try {
                    String rawName = meta.name == null ? "driver.so" : meta.name;
                    imported = importDriverFromUri(uri, rawName);
                } catch (Exception e) {
                    message = e.getMessage() == null ? e.toString() : e.getMessage();
                    Log.w(TAG, "driver import failed", e);
                }
                final String err = message;
                final String okName = imported;
                ui.post(new Runnable() {
                    @Override public void run() {
                        dismissProgress();
                        if (err != null) {
                            new AlertDialog.Builder(LauncherActivity.this)
                                    .setTitle("Driver import failed")
                                    .setMessage(err)
                                    .setPositiveButton(android.R.string.ok, null)
                                    .show();
                            return;
                        }
                        String dir = driversDir.getAbsolutePath();
                        if (!dir.endsWith("/")) dir += "/";
                        writeEnv(okName, dir);
                        refreshDrivers();
                        toast("Imported and selected " + okName);
                    }
                });
            }
        });
    }

    /** Imports a raw ARM64 ELF .so or a driver .zip (Turnip packs ship libvulkan_freedreno.so in one). */
    private String importDriverFromUri(Uri uri, String rawName) throws IOException {
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("Cannot open the selected file");
        BufferedInputStream bin = new BufferedInputStream(in, 1 << 20);
        try {
            bin.mark(8);
            byte[] head = new byte[4];
            int n = readFully(bin, head);
            bin.reset();
            if (n == 4 && head[0] == 'P' && head[1] == 'K' && (head[2] == 3 || head[2] == 5)) {
                return importDriverZip(bin, rawName);
            }
            if (n == 4 && head[0] == 0x7f && head[1] == 'E' && head[2] == 'L' && head[3] == 'F') {
                String name = driverFileName(rawName, false);
                File tmp = new File(driversDir, name + ".part");
                long copied = 0;
                boolean ok = false;
                FileOutputStream out = new FileOutputStream(tmp);
                try {
                    byte[] buf = new byte[256 * 1024];
                    int r;
                    while ((r = bin.read(buf)) > 0) {
                        out.write(buf, 0, r);
                        copied += r;
                    }
                    out.close();
                    ok = true;
                } finally {
                    if (!ok) {
                        try { out.close(); } catch (IOException ignored) {}
                        //noinspection ResultOfMethodCallIgnored
                        tmp.delete();
                    }
                }
                return finishDriver(tmp, name, copied);
            }
            throw new IOException("That file is not a Vulkan driver. Choose a driver .so (ARM64) or a driver .zip containing one.");
        } finally {
            try { bin.close(); } catch (IOException ignored) {}
        }
    }

    private String importDriverZip(BufferedInputStream bin, String archiveName) throws IOException {
        String archiveDriverName = zipArchiveDriverName(archiveName);
        ZipInputStream zis = new ZipInputStream(bin, StandardCharsets.UTF_8);
        try {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String entryName = entry.getName();
                if (entryName == null) { zis.closeEntry(); continue; }
                entryName = entryName.replace('\\', '/');
                if (entry.isDirectory() || entryName.endsWith("/")) { zis.closeEntry(); continue; }
                if (entryName.startsWith("__MACOSX/") || entryName.contains("/__MACOSX/")) { zis.closeEntry(); continue; }
                String base = baseName(entryName);
                if (base.startsWith("._") || base.equals(".DS_Store")) { zis.closeEntry(); continue; }
                if (!base.toLowerCase(Locale.US).endsWith(".so")) { zis.closeEntry(); continue; }
                String displayName = archiveDriverName != null ? archiveDriverName : driverFileName(base, true);
                // File on disk must have .so extension for validation; env.txt stores the display name with .so
                String fileName = displayName.endsWith(".so") ? displayName : displayName + ".so";
                File tmp = new File(driversDir, fileName + ".part");
                long copied = 0;
                boolean ok = false;
                FileOutputStream out = new FileOutputStream(tmp);
                try {
                    byte[] buf = new byte[256 * 1024];
                    int r;
                    while ((r = zis.read(buf)) > 0) {
                        out.write(buf, 0, r);
                        copied += r;
                    }
                    out.close();
                    ok = true;
                } finally {
                    if (!ok) {
                        try { out.close(); } catch (IOException ignored) {}
                        //noinspection ResultOfMethodCallIgnored
                        tmp.delete();
                    }
                }
                zis.closeEntry();
                if (isElfAarch64(tmp)) return finishDriver(tmp, fileName, copied);
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } finally {
            try { zis.close(); } catch (IOException ignored) {}
        }
        throw new IOException("The .zip has no ARM64 Vulkan driver (.so) inside it.");
    }

    private String finishDriver(File tmp, String name, long size) throws IOException {
        if (size <= 0) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IOException("The driver file is empty.");
        }
        if (!isElfAarch64(tmp)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IOException("Not an ARM64 Vulkan driver: the .so is not an AArch64 ELF library.");
        }
        File dest = new File(driversDir, name);
        if (!tmp.renameTo(dest)) {
            if (!dest.exists() || !dest.delete()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                throw new IOException("Cannot replace " + name);
            }
            if (!tmp.renameTo(dest)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                throw new IOException("Cannot save " + name);
            }
        }
        return name;
    }

    private static String baseName(String path) {
        String s = path.replace('\\', '/');
        int slash = s.lastIndexOf('/');
        return slash >= 0 ? s.substring(slash + 1) : s;
    }

    /** Derives the stored driver name from the picked .zip name so its build label (for example 8G2) survives. */
    private static String zipArchiveDriverName(String raw) {
        String name = baseName(raw);
        name = name.replaceAll("[^A-Za-z0-9._-]", "_");
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".zip.so")) name = name.substring(0, name.length() - 7);
        else if (lower.endsWith(".zip")) name = name.substring(0, name.length() - 4);
        else if (lower.endsWith(".so")) name = name.substring(0, name.length() - 3);
        lower = name.toLowerCase(Locale.US);
        if (name.isEmpty() || lower.equals("driver") || lower.equals("drivers") || lower.equals("download")
                || lower.equals("package") || lower.equals("update") || lower.equals("freedreno")
                || lower.equals("vulkan") || lower.equals("libvulkan_freedreno")) return null;
        return name; // keep original name from zip (e.g., "Turnip-v27.0.0-20261223-r5-8G2-OneUI")
    }

    private static String driverFileName(String raw, boolean fromZip) {
        String name = baseName(raw);
        name = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (fromZip) {
            // fromZip path is only used as fallback; zipArchiveDriverName is preferred
            if (!name.toLowerCase(Locale.US).endsWith(".so")) name = name + ".so";
        } else {
            if (name.toLowerCase(Locale.US).endsWith(".zip")) name = name.substring(0, name.length() - 4);
            if (!name.toLowerCase(Locale.US).endsWith(".so")) name = name + ".so";
        }
        if (!name.startsWith("lib")) name = "lib" + name;
        if (name.equals("lib.so") || name.isEmpty()) name = "libdriver.so";
        return name;
    }

    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int r = in.read(buf, off, buf.length - off);
            if (r < 0) break;
            off += r;
        }
        return off;
    }

    private static boolean isElfAarch64(File f) {
        if (f == null || !f.isFile() || f.length() < 64) return false;
        FileInputStream in = null;
        try {
            byte[] h = new byte[20];
            in = new FileInputStream(f);
            if (readFully(in, h) != h.length) return false;
            if (h[0] != 0x7f || h[1] != 'E' || h[2] != 'L' || h[3] != 'F') return false;
            if (h[4] != 2 || h[5] != 1) return false; // ELF64, little-endian
            int machine = (h[18] & 0xff) | ((h[19] & 0xff) << 8);
            return machine == 0xB7; // EM_AARCH64
        } catch (IOException e) {
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    private static boolean isDriverFile(File f) {
        if (f == null || !f.isFile()) return false;
        String n = f.getName();
        return n.endsWith(".so") && !n.endsWith(".part") && isElfAarch64(f);
    }

    private void confirmDeleteDriver(final File f) {
        new AlertDialog.Builder(this)
                .setTitle("Delete driver?")
                .setMessage(f.getName() + "\n\nThis removes the driver from the app's private files. You can import it again later.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("DELETE", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dialog, int which) {
                        String envDriver = envValue(readEnv(), "DM_VK_DRIVER");
                        if (f.exists() && !f.delete()) {
                            toast("Could not delete " + f.getName());
                            return;
                        }
                        if (f.getName().equals(envDriver)) writeEnv("", "");
                        refreshDrivers();
                        toast("Deleted " + f.getName());
                    }
                })
                .show();
    }

    // env.txt helpers

    private String readText(File file) throws IOException {
        FileInputStream in = new FileInputStream(file);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    private List<String> readEnv() {
        List<String> lines = new ArrayList<>();
        if (externalDir == null) return lines;
        File f = envFile();
        if (!f.isFile()) return lines;
        try {
            String s = readText(f);
            for (String line : s.split("\n", -1)) {
                if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                lines.add(line);
            }
        } catch (IOException e) {
            Log.w(TAG, "env.txt read failed", e);
        }
        return lines;
    }

    private static String envValue(List<String> lines, String key) {
        String value = "";
        for (String line : lines) {
            if (line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            if (line.substring(0, eq).trim().equals(key)) value = line.substring(eq + 1).trim();
        }
        return value;
    }

    private void writeEnv(String driver, String dir) {
        if (externalDir == null) return;
        try {
            externalDir.mkdirs();
            List<String> old = readEnv();
            List<String> out = new ArrayList<>();
            boolean seenDriver = false, seenDir = false;
            for (String line : old) {
                if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                int eq = line.indexOf('=');
                if (eq > 0 && !line.startsWith("#")) {
                    String key = line.substring(0, eq).trim();
                    if (key.equals("DM_VK_DRIVER")) {
                        if (!seenDriver) { out.add("DM_VK_DRIVER=" + driver); seenDriver = true; }
                        continue;
                    }
                    if (key.equals("DM_VK_DRIVER_DIR")) {
                        if (!seenDir) { out.add("DM_VK_DRIVER_DIR=" + dir); seenDir = true; }
                        continue;
                    }
                }
                if (line.isEmpty() && out.isEmpty()) continue;
                out.add(line);
            }
            // drop a trailing empty line from the split, we add one newline at the end
            while (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) out.remove(out.size() - 1);
            if (!seenDriver) out.add("DM_VK_DRIVER=" + driver);
            if (!seenDir) out.add("DM_VK_DRIVER_DIR=" + dir);
            StringBuilder sb = new StringBuilder();
            for (String l : out) sb.append(l).append('\n');
            File env = envFile();
            File tmp = new File(env.getParentFile(), "env.txt.tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            } finally {
                fos.close();
            }
            if (!tmp.renameTo(env)) {
                if (env.exists() && !env.delete()) throw new IOException("Cannot replace env.txt");
                if (!tmp.renameTo(env)) throw new IOException("Cannot write env.txt");
            }
        } catch (Exception e) {
            Log.w(TAG, "env.txt write failed", e);
            toast("Could not write env.txt: " + e.getMessage());
        }
    }

    // ---------------- Launch ----------------

    private void launchGame() {
        if (!dataReady) {
            toast("Import the game data first");
            return;
        }
        try {
            Intent i = new Intent(this, GameActivity.class);
            startActivity(i);
        } catch (Exception e) {
            toast("Could not start the game: " + e.getMessage());
            Log.w(TAG, "launch failed", e);
        }
    }

    // ---------------- Picker result ----------------

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_ZIP) startImport(uri);
        else if (requestCode == REQ_DRIVER) importDriver(uri);
    }

    // ---------------- Progress dialog ----------------

    private void showProgress(String title, String status) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(22);
        box.setPadding(p, p, p, dp(10));
        progressTitle = text(title, 18, FG, true);
        box.addView(progressTitle);
        progressStatus = text(status, 13, MUTED, false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(10);
        progressStatus.setLayoutParams(slp);
        box.addView(progressStatus);
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        blp.topMargin = dp(16);
        progressBar.setLayoutParams(blp);
        box.addView(progressBar);

        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setView(box);
        b.setCancelable(false);
        b.setNegativeButton("CANCEL", new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface dialog, int which) {
                cancelImport = true;
            }
        });
        progressDialog = b.create();
        progressDialog.setCanceledOnTouchOutside(false);
        progressDialog.show();
        Window w = progressDialog.getWindow();
        if (w != null) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void updateProgress(long total, long read, int files, String name, long written) {
        if (progressBar == null) return;
        if (total > 0) {
            int permille = (int) Math.min(1000L, Math.max(0L, read * 1000L / total));
            progressBar.setIndeterminate(false);
            progressBar.setProgress(permille);
            String pct = String.format(Locale.US, "%d%%", permille / 10);
            progressStatus.setText(pct + "  ·  " + human(read) + " / " + human(total) + "  ·  " + files + " files\n" + name);
        } else {
            progressStatus.setText(human(read) + " read  ·  " + files + " files  ·  " + human(written) + " written\n" + name);
        }
    }

    private void dismissProgress() {
        if (progressDialog != null) {
            try { progressDialog.dismiss(); } catch (Exception ignored) {}
            progressDialog = null;
            progressTitle = null;
            progressStatus = null;
            progressBar = null;
        }
    }

    // ---------------- Utilities ----------------

    private static final class Meta {
        String name;
        long size = -1;
    }

    private Meta queryMeta(Uri uri) {
        Meta m = new Meta();
        ContentResolver cr = getContentResolver();
        Cursor c = null;
        try {
            c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0 && !c.isNull(ni)) m.name = c.getString(ni);
                if (si >= 0 && !c.isNull(si)) m.size = c.getLong(si);
            }
        } catch (Exception e) {
            Log.w(TAG, "query failed", e);
        } finally {
            if (c != null) c.close();
        }
        if (m.name == null) {
            String last = uri.getLastPathSegment();
            if (last != null) {
                int slash = last.lastIndexOf('/');
                m.name = slash >= 0 ? last.substring(slash + 1) : last;
            }
        }
        return m;
    }

    private static final class CountingInputStream extends FilterInputStream {
        long count;
        CountingInputStream(InputStream in) { super(in); }
        @Override public int read() throws IOException {
            int r = super.read();
            if (r >= 0) count++;
            return r;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) count += n;
            return n;
        }
    }

    private static String human(long bytes) {
        if (bytes < 0) return "0 B";
        double v = bytes;
        String[] units = {"B", "KB", "MB", "GB", "TB"};
        int u = 0;
        while (v >= 1024 && u < units.length - 1) { v /= 1024; u++; }
        if (u == 0) return bytes + " B";
        return String.format(Locale.US, "%.2f %s", v, units[u]);
    }

    private static String humanTime(long ms) {
        if (ms < 1000) return ms + " ms";
        long s = ms / 1000;
        if (s < 60) return s + " s";
        return (s / 60) + " min " + (s % 60) + " s";
    }
}
