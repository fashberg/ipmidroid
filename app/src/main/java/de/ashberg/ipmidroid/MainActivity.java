package de.ashberg.ipmidroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

// Hostliste mit Power-Status; Tippen = Details/Power, lange drücken = Konsole/Bearbeiten/Löschen
public class MainActivity extends Activity {
    private ListView list;
    private TextView empty;
    private final Set<String> loading = new HashSet<>();
    private final Adapter adapter = new Adapter();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        list = new ListView(this);
        list.setAdapter(adapter);
        list.setClipToPadding(false);
        root.addView(list);
        empty = new TextView(this);
        empty.setText(R.string.hosts_empty);
        empty.setGravity(Gravity.CENTER);
        empty.setTextSize(16);
        root.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        Ui.insets(list);
        Ui.insets(empty);
        setContentView(root);

        list.setOnItemClickListener((p, v, pos, id) -> open(hosts().get(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> { longMenu(hosts().get(pos)); return true; });
    }

    @Override protected void onResume() {
        super.onResume();
        adapter.notifyDataSetChanged();
        empty.setVisibility(hosts().isEmpty() ? View.VISIBLE : View.GONE);
        refreshAll(false);
    }

    private List<Host> hosts() { return HostStore.all(this); }

    private void open(Host h) {
        startActivity(new Intent(this, HostActivity.class).putExtra("id", h.id));
    }

    private void longMenu(Host h) {
        new AlertDialog.Builder(this)
                .setTitle(h.label())
                .setItems(new String[]{getString(R.string.console), getString(R.string.refresh_status),
                        getString(R.string.edit), getString(R.string.delete)}, (d, w) -> {
                    if (w == 0) KvmActivity.start(this, h);
                    else if (w == 1) refresh(h, true);
                    else if (w == 2) startActivity(new Intent(this, EditHostActivity.class).putExtra("id", h.id));
                    else confirmDelete(h);
                })
                .show();
    }

    private void confirmDelete(Host h) {
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.delete_host, h.label()))
                .setPositiveButton(R.string.delete, (d, w) -> {
                    HostStore.remove(this, h.id);
                    onResume();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // Status aller Hosts holen; ohne force nur, wenn älter als 30 s
    private void refreshAll(boolean force) {
        for (Host h : hosts()) {
            StatusCache.Entry e = StatusCache.get(h.id);
            if (force || e == null || System.currentTimeMillis() - e.time > 30000) refresh(h, false);
        }
    }

    private void refresh(Host h, boolean ask) {
        if (h.password.isEmpty() && !ask) return;   // ohne gespeichertes Passwort nur auf Wunsch
        Runnable go = () -> {
            if (!loading.add(h.id)) return;
            adapter.notifyDataSetChanged();
            Ui.bg(this, () -> StatusCache.fetch(h), (p, err) -> {
                loading.remove(h.id);
                if (err != null) StatusCache.put(h.id, null, Ui.msg(this, err));
                HostStore.save(this);   // erkannter Typ
                adapter.notifyDataSetChanged();
                if (ask) Ui.trust(this, h, err, () -> refresh(h, true), null);
            });
        };
        if (ask) Ui.withPassword(this, h, go); else go.run();
    }

    @Override public boolean onCreateOptionsMenu(Menu m) {
        m.add(0, 1, 0, R.string.add).setIcon(android.R.drawable.ic_menu_add).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        m.add(0, 2, 0, R.string.refresh).setIcon(android.R.drawable.ic_popup_sync).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        m.add(0, 3, 0, R.string.privacy);
        return true;
    }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == 1) { startActivity(new Intent(this, EditHostActivity.class)); return true; }
        if (i.getItemId() == 2) { refreshAll(true); return true; }
        if (i.getItemId() == 3) {
            String url = getString(R.string.privacy_url);
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (ActivityNotFoundException e) {
                Ui.toast(this, url);    // kein Browser
            }
            return true;
        }
        return super.onOptionsItemSelected(i);
    }

    // ---- Zeilen: Statuspunkt | Name + Adresse | Statustext
    static void statusView(Activity a, Host h, boolean busy, View dot, TextView label) {
        StatusCache.Entry e = StatusCache.get(h.id);
        int color;
        String text;
        if (busy) { color = a.getColor(R.color.unknown); text = "…"; }
        else if (e == null) { color = a.getColor(R.color.unknown); text = h.password.isEmpty() ? a.getString(R.string.status_password) : "?"; }
        else if (e.power == null) { color = a.getColor(R.color.off); text = a.getString(R.string.error); }
        else if (e.power == Bmc.Power.ON) { color = a.getColor(R.color.on); text = Ui.powerName(a, e.power); }
        else if (e.power == Bmc.Power.OFF) { color = a.getColor(R.color.unknown); text = Ui.powerName(a, e.power); }
        else { color = a.getColor(R.color.unknown); text = "?"; }
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        dot.setBackground(g);
        if (label != null) label.setText(text);
    }

    private class Adapter extends BaseAdapter {
        @Override public int getCount() { return hosts().size(); }
        @Override public Object getItem(int i) { return hosts().get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int pos, View v, ViewGroup parent) {
            MainActivity a = MainActivity.this;
            if (v == null) {
                LinearLayout row = new LinearLayout(a);
                row.setGravity(Gravity.CENTER_VERTICAL);
                int p = Ui.dp(a, 16);
                row.setPadding(p, Ui.dp(a, 12), p, Ui.dp(a, 12));
                View dot = new View(a);
                dot.setId(R.id.row_dot);
                row.addView(dot, new LinearLayout.LayoutParams(Ui.dp(a, 14), Ui.dp(a, 14)));
                LinearLayout texts = new LinearLayout(a);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(p, 0, p, 0);
                TextView name = new TextView(a);
                name.setId(R.id.row_name);
                name.setTextSize(18);
                name.setTypeface(Typeface.DEFAULT_BOLD);
                texts.addView(name);
                TextView sub = new TextView(a);
                sub.setId(R.id.row_sub);
                sub.setTextSize(13);
                texts.addView(sub);
                row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
                TextView st = new TextView(a);
                st.setId(R.id.row_state);
                st.setTextSize(14);
                st.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(st);
                v = row;
            }
            Host h = hosts().get(pos);
            ((TextView) v.findViewById(R.id.row_name)).setText(h.label());
            StatusCache.Entry e = StatusCache.get(h.id);
            String sub = h.address + (h.user.isEmpty() ? "" : " · " + h.user);
            if (e != null && e.error != null) sub += "\n" + e.error;
            ((TextView) v.findViewById(R.id.row_sub)).setText(sub);
            statusView(a, h, loading.contains(h.id), v.findViewById(R.id.row_dot), v.findViewById(R.id.row_state));
            return v;
        }
    }
}
