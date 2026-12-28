package de.ashberg.ipmidroid;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

// Ein Host: Power-Status, Power-Aktionen, Remote-Konsole
public class HostActivity extends Activity {
    private Host host;
    private View dot;
    private TextView status, info;
    private boolean busy;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        host = HostStore.get(this, getIntent().getStringExtra("id"));
        if (host == null) { finish(); return; }
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);

        int p = Ui.dp(this, 20);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(p, p, p, p);

        LinearLayout st = new LinearLayout(this);
        st.setGravity(Gravity.CENTER_VERTICAL);
        dot = new View(this);
        st.addView(dot, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
        status = new TextView(this);
        status.setTextSize(26);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setPadding(Ui.dp(this, 14), 0, 0, 0);
        st.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        Button refresh = new Button(this);
        refresh.setText(R.string.refresh);
        refresh.setOnClickListener(v -> refresh());
        st.addView(refresh);
        col.addView(st);

        info = new TextView(this);
        info.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 16));
        col.addView(info);

        Button kvm = big(getString(R.string.console), getColor(R.color.accent));
        kvm.setOnClickListener(v -> KvmActivity.start(this, host));
        col.addView(kvm);

        TextView h = new TextView(this);
        h.setText(R.string.power);
        h.setTextSize(14);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(0, Ui.dp(this, 20), 0, Ui.dp(this, 4));
        col.addView(h);
        addPower(col, Bmc.Action.ON, R.color.on);
        addPower(col, Bmc.Action.SOFT_OFF, 0);
        addPower(col, Bmc.Action.HARD_OFF, R.color.off);
        addPower(col, Bmc.Action.RESET, R.color.off);
        addPower(col, Bmc.Action.CYCLE, R.color.off);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        sv.setClipToPadding(false);
        Ui.insets(sv);
        setContentView(sv);
    }

    private Button big(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(17);
        b.setAllCaps(false);
        if (color != 0) {
            b.setBackgroundTintList(ColorStateList.valueOf(color));
            b.setTextColor(0xFFFFFFFF);
        }
        b.setMinHeight(Ui.dp(this, 56));
        return b;
    }

    private void addPower(LinearLayout col, Bmc.Action a, int color) {
        Button b = big(Ui.actionName(this, a), color != 0 ? getColor(color) : 0);
        b.setOnClickListener(v -> Ui.power(this, host, a, (s, e) -> show()));
        col.addView(b);
    }

    @Override protected void onResume() {
        super.onResume();
        Host h = HostStore.get(this, host.id);
        if (h == null) { finish(); return; }
        host = h;
        setTitle(host.label());
        show();
        StatusCache.Entry e = StatusCache.get(host.id);
        if (e == null || e.error != null || System.currentTimeMillis() - e.time > 10000) {
            if (!host.password.isEmpty()) refresh();
        }
    }

    private void refresh() {
        if (busy) return;
        Ui.withPassword(this, host, () -> {
            busy = true;
            show();
            Ui.bg(this, () -> StatusCache.fetch(host), (p, err) -> {
                busy = false;
                if (err != null) StatusCache.put(host.id, null, Ui.msg(this, err));
                HostStore.save(this);
                show();
                Ui.trust(this, host, err, this::refresh, null);
            });
        });
    }

    private void show() {
        MainActivity.statusView(this, host, busy, dot, status);
        StatusCache.Entry e = StatusCache.get(host.id);
        String t = host.address + "\n" + getString(R.string.host_user, host.user);
        String type = host.effectiveType();
        if (!type.isEmpty()) t += "\n" + getString(Host.AUTO.equals(host.type) ? R.string.host_type_detected : R.string.host_type,
                typeLabel(this, type));
        if (e != null && e.error != null) t += "\n\n" + e.error;
        info.setText(t);
    }

    static String typeLabel(Activity a, String t) {
        switch (t) {
            case Host.AMI: return "AMI MegaRAC";
            case Host.ATEN: return "Supermicro (ATEN)";
            case Host.REDFISH: return a.getString(R.string.type_redfish);
            default: return a.getString(R.string.type_auto);
        }
    }

    @Override public boolean onCreateOptionsMenu(Menu m) {
        m.add(0, 1, 0, R.string.edit).setIcon(android.R.drawable.ic_menu_edit).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        return true;
    }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == 1) {
            startActivity(new Intent(this, EditHostActivity.class).putExtra("id", host.id));
            return true;
        }
        if (i.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(i);
    }
}
