package de.ashberg.ipmidroid;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

// Ein BMC-Eintrag der Hostliste
public class Host {
    // Typ der Weboberfläche: AUTO wird beim ersten Kontakt erkannt und dann als detected gemerkt
    public static final String AUTO = "auto", AMI = "ami", ATEN = "aten", REDFISH = "redfish";

    public String id = UUID.randomUUID().toString();
    public String name = "";
    public String address = "";      // IP oder Hostname, optional mit :port oder https://
    public String user = "ADMIN";
    public String password = "";     // nur im Speicher, gespeichert verschlüsselt (wenn savePassword)
    public boolean savePassword = true;
    public String type = AUTO;
    public String detected = "";     // erkannter Typ bei AUTO
    public boolean ignoreCert;       // ungültige/selbstsignierte TLS-Zertifikate akzeptieren
    public String hostLayout = "us"; // Tastaturbelegung des Zielsystems für eingetippten Text: us | de

    public String label() { return name.isEmpty() ? address : name; }

    public String effectiveType() { return AUTO.equals(type) ? detected : type; }

    // Basis-URL ohne Schrägstrich am Ende; ohne Schema wird https angenommen
    public String baseUrl() {
        String a = address.trim();
        while (a.endsWith("/")) a = a.substring(0, a.length() - 1);
        if (!a.startsWith("http://") && !a.startsWith("https://")) a = "https://" + a;
        return a;
    }

    JSONObject toJson(String encPw) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id).put("name", name).put("address", address).put("user", user)
                .put("savePassword", savePassword).put("type", type).put("detected", detected)
                .put("hostLayout", hostLayout).put("ignoreCert", ignoreCert);
        if (encPw != null) o.put("pw", encPw);
        return o;
    }

    static Host fromJson(JSONObject o) {
        Host h = new Host();
        h.id = o.optString("id", h.id);
        h.name = o.optString("name");
        h.address = o.optString("address");
        h.user = o.optString("user");
        h.savePassword = o.optBoolean("savePassword", true);
        h.type = o.optString("type", AUTO);
        h.detected = o.optString("detected");
        h.hostLayout = o.optString("hostLayout", "us");
        // Hosts aus Versionen ohne diese Einstellung: dort wurde nie geprüft, also weiter verbinden können
        h.ignoreCert = o.optBoolean("ignoreCert", true);
        return h;
    }
}
