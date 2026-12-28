package de.ashberg.ipmidroid;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

// Host anlegen/bearbeiten
public class EditHostActivity extends Activity {
    private static final String[] TYPES = {Host.AUTO, Host.AMI, Host.ATEN, Host.REDFISH};
    private static final int[] TYPE_NAMES = {
            R.string.type_name_auto, R.string.type_name_ami, R.string.type_name_aten, R.string.type_name_redfish};
    private static final String[] LAYOUTS = {"us", "de"};
    private static final int[] LAYOUT_NAMES = {R.string.layout_us, R.string.layout_de};

    private Host host;
    private boolean isNew;
    private EditText name, address, user, password;
    private CheckBox save, show, trusted;
    private Spinner type, layout;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        String id = getIntent().getStringExtra("id");
        Host stored = id != null ? HostStore.get(this, id) : null;
        isNew = stored == null;
        host = new Host();
        if (stored != null) {
            host.id = stored.id; host.name = stored.name; host.address = stored.address; host.user = stored.user;
            host.password = stored.password; host.savePassword = stored.savePassword; host.type = stored.type;
            host.detected = stored.detected; host.hostLayout = stored.hostLayout;
            host.certPin = stored.certPin;
        }
        setTitle(isNew ? R.string.new_host : R.string.edit_host);

        int p = Ui.dp(this, 20);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(p, p, p, p);
        name = field(col, R.string.field_name, host.name, InputType.TYPE_CLASS_TEXT);
        address = field(col, R.string.field_address, host.address,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        trusted = new CheckBox(this);       // Haken weg = bestätigtes Zertifikat vergessen
        col.addView(trusted);
        showPin();
        user = field(col, R.string.field_user, host.user, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        password = field(col, R.string.field_password, host.password, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        show = new CheckBox(this);
        show.setText(R.string.show_password);
        show.setOnCheckedChangeListener((v, on) -> {
            password.setInputType(InputType.TYPE_CLASS_TEXT
                    | (on ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            password.setSelection(password.length());
        });
        col.addView(show);
        save = new CheckBox(this);
        save.setText(R.string.save_password_keystore);
        save.setChecked(host.savePassword);
        col.addView(save);

        label(col, R.string.field_type);
        type = spinner(col, TYPE_NAMES, indexOf(TYPES, host.type));
        label(col, R.string.field_layout);
        layout = spinner(col, LAYOUT_NAMES, indexOf(LAYOUTS, host.hostLayout));

        Button test = new Button(this);
        test.setText(R.string.test_connection);
        test.setOnClickListener(v -> test());
        col.addView(test);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        sv.setClipToPadding(false);
        Ui.insets(sv);
        setContentView(sv);
    }

    private static int indexOf(String[] a, String v) {
        for (int i = 0; i < a.length; i++) if (a[i].equals(v)) return i;
        return 0;
    }

    private void label(LinearLayout col, int t) {
        TextView l = new TextView(this);
        l.setText(t);
        l.setPadding(0, Ui.dp(this, 14), 0, 0);
        col.addView(l);
    }

    private EditText field(LinearLayout col, int hint, String value, int input) {
        label(col, hint);
        EditText e = new EditText(this);
        e.setSingleLine(true);      // vor setInputType(), sonst hebt es die Passwort-Maskierung auf
        e.setInputType(input);
        e.setText(value);
        col.addView(e);
        return e;
    }

    private Spinner spinner(LinearLayout col, int[] names, int sel) {
        String[] items = new String[names.length];
        for (int i = 0; i < items.length; i++) items[i] = getString(names[i]);
        Spinner s = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        s.setSelection(sel);
        col.addView(s);
        return s;
    }

    private void showPin() {
        boolean pinned = !host.certPin.isEmpty();
        trusted.setVisibility(pinned ? View.VISIBLE : View.GONE);
        trusted.setChecked(pinned);
        if (pinned) trusted.setText(getString(R.string.cert_trusted, host.certPin.substring(0, 23) + "…"));
    }

    private boolean collect() {
        String a = address.getText().toString().trim();
        if (a.isEmpty()) { address.setError(getString(R.string.address_missing)); return false; }
        String t = TYPES[type.getSelectedItemPosition()];
        if (!a.equals(host.address) || !t.equals(host.type)) host.detected = "";
        if (!a.equals(host.address) || !trusted.isChecked()) host.certPin = "";
        showPin();
        host.name = name.getText().toString().trim();
        host.address = a;
        host.user = user.getText().toString().trim();
        host.password = password.getText().toString();
        host.savePassword = save.isChecked();
        host.type = t;
        host.hostLayout = LAYOUTS[layout.getSelectedItemPosition()];
        return true;
    }

    private void test() {
        if (!collect()) return;
        Host h = host;
        Ui.toast(this, getString(R.string.connecting));
        Ui.bg(this, () -> {
            Bmc b = Bmc.open(h);
            try { return getString(R.string.test_result, b.typeName(), Ui.powerName(this, b.status())); } finally { b.logout(); }
        }, (r, err) -> {
            if (Ui.trust(this, h, err, () -> { showPin(); test(); }, null)) return;
            new AlertDialog.Builder(this)
                    .setTitle(err == null ? R.string.test_ok : R.string.error)
                    .setMessage(err == null ? r : Ui.msg(this, err))
                    .setPositiveButton(R.string.ok, null)
                    .show();
        });
    }

    @Override public boolean onCreateOptionsMenu(Menu m) {
        m.add(0, 1, 0, R.string.save).setIcon(android.R.drawable.ic_menu_save).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        return true;
    }

    @Override public boolean onOptionsItemSelected(MenuItem i) {
        if (i.getItemId() == 1) {
            if (collect()) {
                HostStore.put(this, host);
                finish();
            }
            return true;
        }
        if (i.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(i);
    }
}
