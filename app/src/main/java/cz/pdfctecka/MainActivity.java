package cz.pdfctecka;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final int PICK = 1;
    private List<Library.Item> items = new ArrayList<>();
    private final Adapter adapter = new Adapter();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int p = Ui.dp(this, 16);
        LinearLayout root = Ui.root(this);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextAppearance(android.R.style.TextAppearance_Material_Headline);
        title.setPadding(p, p, p, p);
        root.addView(title);

        FrameLayout body = new FrameLayout(this);
        ListView list = new ListView(this);
        TextView empty = new TextView(this);
        empty.setText(R.string.empty);
        empty.setTextSize(16);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(2 * p, p, 2 * p, p);
        body.addView(list);
        body.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        list.setEmptyView(empty);
        list.setAdapter(adapter);
        list.setOnItemClickListener((a, v, i, id) -> read(items.get(i).uri, true));
        list.setOnItemLongClickListener((a, v, i, id) -> { menu(items.get(i)); return true; });
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        Button open = new Button(this, null, android.R.attr.buttonStyle,
                android.R.style.Widget_Material_Button_Colored);
        open.setText(R.string.open);
        open.setOnClickListener(v -> pick());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 60));
        lp.setMargins(p, p / 2, p, p / 2);
        root.addView(open, lp);
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void pick() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf"), PICK);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.open_failed, Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK && res == RESULT_OK && data != null && data.getData() != null) {
            read(data.getData(), false);
        }
    }

    private void read(Uri uri, boolean saved) {
        startActivity(new Intent(this, ReaderActivity.class).setDataAndType(uri, "application/pdf")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(ReaderActivity.SAVED, saved));
    }

    private void menu(Library.Item it) {
        String[] actions = {getString(R.string.share), getString(R.string.delete)};
        new AlertDialog.Builder(this).setTitle(it.name).setItems(actions, (d, which) -> {
            if (which == 0) share(it); else confirmDelete(it);
        }).show();
    }

    private void share(Library.Item it) {
        Intent s = new Intent(Intent.ACTION_SEND).setType("application/pdf")
                .putExtra(Intent.EXTRA_STREAM, it.uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        s.setClipData(android.content.ClipData.newRawUri(it.name, it.uri));
        startActivity(Intent.createChooser(s, null));
    }

    private void confirmDelete(Library.Item it) {
        new AlertDialog.Builder(this).setMessage(getString(R.string.delete_q, it.name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (d, w) -> {
                    try {
                        getContentResolver().delete(it.uri, null, null);
                    } catch (RuntimeException e) {
                        Toast.makeText(this, R.string.delete_failed, Toast.LENGTH_LONG).show();
                    }
                    refresh();
                }).show();
    }

    private void refresh() {
        items = Library.list(this);
        adapter.notifyDataSetChanged();
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View v, ViewGroup parent) {
            if (v == null) v = getLayoutInflater().inflate(android.R.layout.simple_list_item_2, parent, false);
            Library.Item it = items.get(i);
            ((TextView) v.findViewById(android.R.id.text1)).setText(it.name);
            ((TextView) v.findViewById(android.R.id.text2)).setText(
                    Formatter.formatShortFileSize(MainActivity.this, it.size) + " · "
                            + DateUtils.formatDateTime(MainActivity.this, it.modified,
                            DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR));
            return v;
        }
    }
}
