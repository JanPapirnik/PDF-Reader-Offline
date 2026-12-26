package cz.pdfctecka;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.pdf.LoadParams;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.FileUtils;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ReaderActivity extends Activity {
    static final String SAVED = "cz.pdfctecka.SAVED";

    /** Jediné vlákno: PdfRenderer není bezpečný pro souběžný přístup. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PdfView pdf;
    private TextView title, status, pageLabel;
    private Button save;
    private volatile PdfRenderer renderer; // zapisuje jen worker
    private volatile File file;
    private String name = "dokument.pdf";
    private String positionKey;
    private AlertDialog passwordDialog;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int p = Ui.dp(this, 12);
        LinearLayout root = Ui.root(this);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(p, 0, 0, 0);

        title = new TextView(this);
        title.setTextSize(16);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        pageLabel = new TextView(this);
        pageLabel.setPadding(p, p, p, p);
        pageLabel.setOnClickListener(v -> askPage());
        bar.addView(pageLabel);

        Button night = new Button(this, null, android.R.attr.borderlessButtonStyle);
        night.setMinWidth(0);
        night.setMinimumWidth(0);
        night.setOnClickListener(v -> {
            boolean on = !settings().getBoolean("night", false);
            settings().edit().putBoolean("night", on).apply();
            applyNight(night, on);
        });
        bar.addView(night);

        save = new Button(this, null, android.R.attr.borderlessButtonStyle);
        save.setText(R.string.save);
        save.setVisibility(View.GONE);
        save.setOnClickListener(v -> save());
        bar.addView(save);
        root.addView(bar, new LinearLayout.LayoutParams(-1, Ui.dp(this, 56)));

        FrameLayout body = new FrameLayout(this);
        pdf = new PdfView(this, worker, (page, count) -> pageLabel.setText(page + 1 + " / " + count));
        body.addView(pdf);
        applyNight(night, settings().getBoolean("night", false));
        status = new TextView(this);
        status.setText(R.string.loading);
        status.setTextSize(16);
        status.setGravity(Gravity.CENTER);
        status.setPadding(2 * p, p, 2 * p, p);
        body.addView(status, new FrameLayout.LayoutParams(-1, -1));
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        Intent i = getIntent();
        Uri uri = Intent.ACTION_SEND.equals(i.getAction())
                ? i.getParcelableExtra(Intent.EXTRA_STREAM) : i.getData();
        if (uri == null || !"content".equals(uri.getScheme())) {
            status.setText(R.string.open_failed);
            return;
        }
        boolean saved = i.getBooleanExtra(SAVED, false);
        worker.execute(() -> load(uri, saved));
    }

    private void load(Uri uri, boolean saved) {
        try {
            String n = queryName(uri);
            // PdfRenderer potřebuje soubor s náhodným přístupem, cloudové zdroje ho nemusí nabízet.
            File f = File.createTempFile("pdf", ".pdf", getCacheDir());
            file = f;
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(f)) {
                if (in == null) throw new IOException("null stream");
                FileUtils.copy(in, out);
            }
            show(n, saved, null);
        } catch (IOException | RuntimeException e) {
            fail(R.string.open_failed);
        }
    }

    private PdfRenderer openRenderer(String password) throws IOException {
        ParcelFileDescriptor fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        try {
            if (password != null && Build.VERSION.SDK_INT >= 35) {
                return new PdfRenderer(fd, new LoadParams.Builder().setPassword(password).build());
            }
            return new PdfRenderer(fd);
        } catch (IOException | RuntimeException e) {
            fd.close();
            throw e;
        }
    }

    /** Běží na workeru; password je null při prvním pokusu. */
    private void show(String n, boolean saved, String password) {
        try {
            PdfRenderer r = openRenderer(password);
            renderer = r;
            float[] ratios = new float[r.getPageCount()];
            for (int k = 0; k < ratios.length; k++) {
                try (PdfRenderer.Page pg = r.openPage(k)) {
                    ratios[k] = pg.getHeight() / (float) Math.max(1, pg.getWidth());
                }
            }
            String key = n + ":" + file.length();
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                name = n;
                positionKey = key;
                title.setText(n);
                status.setVisibility(View.GONE);
                save.setVisibility(saved ? View.GONE : View.VISIBLE);
                pdf.setDocument(r, ratios, positions().getInt(key, 0));
            });
        } catch (SecurityException e) {
            // PdfRenderer takto hlásí chybějící nebo nesprávné heslo.
            if (Build.VERSION.SDK_INT >= 35) {
                runOnUiThread(() -> askPassword(n, saved, password != null));
            } else {
                fail(R.string.encrypted);
            }
        } catch (IOException | RuntimeException e) {
            fail(R.string.open_failed);
        }
    }

    private void askPassword(String n, boolean saved, boolean wrong) {
        if (isFinishing() || isDestroyed()) return;
        EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        in.setHint(R.string.password);
        passwordDialog = new AlertDialog.Builder(this)
                .setTitle(wrong ? R.string.password_wrong : R.string.password_needed)
                .setView(in)
                .setNegativeButton(R.string.cancel, (d, w) -> finish())
                .setOnCancelListener(d -> finish())
                .setPositiveButton(R.string.open_locked, (d, w) -> {
                    String password = in.getText().toString();
                    worker.execute(() -> show(n, saved, password));
                }).create();
        passwordDialog.setCanceledOnTouchOutside(false);
        passwordDialog.show();
        in.requestFocus();
    }

    private void fail(int msg) {
        runOnUiThread(() -> status.setText(msg));
    }

    private String queryName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !TextUtils.isEmpty(c.getString(0))) return c.getString(0);
        } catch (RuntimeException ignored) {
            // Poskytovatel nemusí název podporovat.
        }
        return "dokument.pdf";
    }

    private void save() {
        save.setEnabled(false);
        worker.execute(() -> {
            String err = null;
            try {
                Library.save(getApplicationContext(), file, name);
            } catch (IOException | RuntimeException e) {
                err = String.valueOf(e.getMessage());
            }
            String error = err;
            runOnUiThread(() -> {
                Toast.makeText(getApplicationContext(), error == null ? getString(R.string.saved)
                        : getString(R.string.save_failed, error), Toast.LENGTH_LONG).show();
                save.setEnabled(true);
                if (error == null) save.setVisibility(View.GONE);
            });
        });
    }

    private void askPage() {
        int count = pdf.pageCount();
        if (count == 0) return;
        EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_NUMBER);
        new AlertDialog.Builder(this).setTitle(getString(R.string.go_to, count)).setView(in)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    try {
                        int n = Integer.parseInt(in.getText().toString());
                        pdf.goTo(Math.max(1, Math.min(count, n)) - 1);
                    } catch (NumberFormatException ignored) {
                        // Prázdný nebo příliš dlouhý vstup.
                    }
                }).show();
        in.requestFocus();
    }

    private void applyNight(Button button, boolean on) {
        button.setText(on ? R.string.day : R.string.night);
        pdf.setNight(on);
    }

    private SharedPreferences settings() {
        return getSharedPreferences("settings", MODE_PRIVATE);
    }

    private SharedPreferences positions() {
        return getSharedPreferences("positions", MODE_PRIVATE);
    }

    @Override protected void onPause() {
        super.onPause();
        if (positionKey != null) positions().edit().putInt(positionKey, pdf.currentPage()).apply();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (passwordDialog != null) passwordDialog.dismiss();
        pdf.release();
        worker.execute(() -> {
            if (renderer != null) renderer.close();
            if (file != null) file.delete();
        });
        worker.shutdown();
    }
}
