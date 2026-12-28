package de.ashberg.ipmidroid;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Zugriff auf ein BMC. Drei Familien:
//  AMI MegaRAC SPX (Supermicro X13/H13, ASUS ASMB, Gigabyte, ...): /api/session, HTML5-Viewer /viewer.html
//  Supermicro/ATEN (X9/X10/X11/X12):                               /cgi/login.cgi, /cgi/ipmi.cgi, HTML5-iKVM
//  Redfish (alle neueren BMCs, nur Power):                          /redfish/v1/Systems/.../Actions/ComputerSystem.Reset
public abstract class Bmc {
    public enum Power { ON, OFF, UNKNOWN }
    public enum Action { ON, SOFT_OFF, HARD_OFF, RESET, CYCLE }

    // Fehler mit Text für den Benutzer
    public static class BmcException extends Exception {
        final int res;          // Text als Ressource, übersetzt wird erst in Ui.msg()
        final Object[] args;

        public BmcException(int res, Object... args) {
            this.res = res;
            this.args = args;
        }
    }

    // gibt es den Pfad nicht -> anderer BMC-Typ ausprobieren
    static class NotThisType extends Exception { }

    final Host host;
    final String base;
    final Http http;

    Bmc(Host h) { host = h; base = h.baseUrl(); http = new Http(h.ignoreCert); }

    abstract void login() throws Exception;
    public abstract Power status() throws Exception;
    public abstract void power(Action a) throws Exception;
    public void logout() { }

    public boolean hasKvm() { return false; }
    // Fernkonsole: die WebView lädt zuerst kvmStartUrl() (nur damit die Seite im Ursprung des BMC läuft und die
    // Zertifikatsausnahme greift), dann läuft dort kvmBootstrapJs(): meldet sich per fetch an (Cookie und
    // sessionStorage liegen so in der WebView) und springt zum Viewer.
    public String kvmStartUrl() { return base + "/ipmidroid-start"; }
    public String kvmBootstrapJs() { return null; }
    // beim Schließen in der WebView ausführen (Sitzung abmelden)
    public String kvmLogoutJs() { return null; }
    public String typeName() { return ""; }

    public static Bmc create(Host h, String type) {
        switch (type) {
            case Host.AMI: return new Ami(h);
            case Host.ATEN: return new Aten(h);
            default: return new Redfish(h);
        }
    }

    // anmelden; bei AUTO den Typ erkennen (Reihenfolge AMI, ATEN, Redfish) und in host.detected merken
    public static Bmc open(Host h) throws Exception {
        String t = h.effectiveType();
        if (t != null && !t.isEmpty()) {
            Bmc b = create(h, t);
            try {
                b.login();
                return b;
            } catch (NotThisType e) {
                if (!Host.AUTO.equals(h.type)) throw new BmcException(R.string.err_wrong_type, b.typeName());
                // Firmware gewechselt? neu erkennen
            }
        }
        for (String type : new String[]{Host.AMI, Host.ATEN, Host.REDFISH}) {
            Bmc b = create(h, type);
            try {
                b.login();
                h.detected = type;
                return b;
            } catch (NotThisType e) {
                // nächster Typ
            }
        }
        throw new BmcException(R.string.err_unknown_bmc);
    }

    static void check(Http.Resp r, String what) throws BmcException {
        if (r.code == 401 || r.code == 403) throw new BmcException(R.string.err_forbidden, what, r.code);
        if (r.code >= 300) throw new BmcException(R.string.err_http, what, r.code);
    }

    // ================================================================ AMI MegaRAC SPX
    static class Ami extends Bmc {
        JSONObject session;
        String csrf;

        Ami(Host h) { super(h); }

        @Override public String typeName() { return "AMI MegaRAC"; }

        @Override void login() throws Exception {
            Http.Resp r = http.post(base + "/api/session",
                    Http.form("username", host.user, "password", host.password, "certlogin", "0"), null);
            if (r.code == 404 || r.code == 405 || !r.body.trim().startsWith("{")) throw new NotThisType();
            if (r.code == 401 || r.code == 403) throw new BmcException(R.string.err_login_credentials);
            check(r, "Login");
            session = new JSONObject(r.body);
            if (!session.has("CSRFToken")) throw new NotThisType();
            if (session.optInt("ok", 0) != 0) throw new BmcException(R.string.err_login_code, session.optInt("ok"));
            csrf = session.getString("CSRFToken");
            http.headers.put("X-CSRFTOKEN", csrf);
        }

        @Override public Power status() throws Exception {
            Http.Resp r = http.get(base + "/api/chassis-status");
            check(r, "Status");
            return new JSONObject(r.body).optInt("power_status", -1) == 1 ? Power.ON : Power.OFF;
        }

        @Override public void power(Action a) throws Exception {
            int cmd;
            switch (a) {
                case ON: cmd = 1; break;
                case HARD_OFF: cmd = 0; break;
                case CYCLE: cmd = 2; break;
                case RESET: cmd = 3; break;
                default: cmd = 5; break;    // ACPI-Shutdown
            }
            Http.Resp r = http.post(base + "/api/actions/power", "{\"power_command\":" + cmd + "}", "application/json");
            check(r, "Power");
        }

        @Override public void logout() {
            try { http.req("DELETE", base + "/api/session", null, null); } catch (IOException ignored) { }
        }

        @Override public boolean hasKvm() { return true; }

        // macht, was die Weboberfläche nach dem Login tut: Werte in den sessionStorage, die viewer.html liest
        // (Feature-Liste aus /api/configuration/project, sonst fehlt KVM_SESSION_RECONNECT und das BMC lehnt
        // die Videositzung mit "Invalid Session Information To Reconnect" ab)
        @Override public String kvmBootstrapJs() {
            return "(function(){var U=" + JSONObject.quote(host.user) + ",P=" + JSONObject.quote(host.password) + ";"
                    + "var fail=function(m){IPMIdroid.fail(m);};"
                    + "fetch('/api/session',{method:'POST',credentials:'include',"
                    + "headers:{'Content-Type':'application/x-www-form-urlencoded'},"
                    + "body:'username='+encodeURIComponent(U)+'&password='+encodeURIComponent(P)+'&certlogin=0'})"
                    + ".then(function(r){if(r.status==401||r.status==403)throw 'login';return r.json();})"
                    + ".then(function(d){if(d.ok!==0||!d.CSRFToken)return fail('login');"
                    + "var n=['Callback','User','Operator','Administrator','OEM'];"
                    + "var s={garc:d.CSRFToken,privilege_id:''+d.privilege,extended_privilege:''+d.extendedpriv,"
                    + "session_id:''+d.racsession_id,username:U,kvm_access:'1',vmedia_access:'1',"
                    + "privilege:n[Math.max(0,Math.min(4,d.privilege-1))],id:''+d.user_id,since:''+Math.floor(Date.now()/1000)};"
                    + "for(var k in s)sessionStorage.setItem(k,s[k]);"
                    + "var go=function(){location.replace('/viewer.html');};"
                    + "fetch('/api/configuration/project',{headers:{'X-CSRFTOKEN':s.garc},credentials:'include'})"
                    + ".then(function(r){return r.ok?r.json():[];})"
                    + ".then(function(f){sessionStorage.setItem('features',JSON.stringify(f));go();},go);"
                    + "},function(e){fail(''+e);});})();";
        }

        @Override public String kvmLogoutJs() {
            return "try{window._video&&window._video.stop&&window._video.stop();}catch(e){}"
                    + "fetch('/api/session',{method:'DELETE',credentials:'include',"
                    + "headers:{'X-CSRFTOKEN':sessionStorage.getItem('garc')||''}});";
        }
    }

    // ================================================================ Supermicro / ATEN (X9 .. X12)
    static class Aten extends Bmc {
        Aten(Host h) { super(h); }

        @Override public String typeName() { return "Supermicro"; }

        @Override void login() throws Exception {
            Http.Resp r = http.post(base + "/cgi/login.cgi", Http.form("name", host.user, "pwd", host.password), null);
            if (r.code == 404 || r.code == 405) throw new NotThisType();
            String sid = http.cookies.get("SID");
            if (sid == null || sid.isEmpty()) {
                if (r.code < 400 && r.body.toLowerCase(Locale.ROOT).contains("url_redirect")) throw new BmcException(R.string.err_login);
                if (r.code < 400 && (r.body.contains("login") || r.body.contains("LOGIN")))
                    throw new BmcException(R.string.err_login_credentials);
                throw new NotThisType();
            }
            // neuere Firmware verlangt ein CSRF-Token (steht im Hauptmenü)
            try {
                Http.Resp m = http.get(base + "/cgi/url_redirect.cgi?url_name=topmenu");
                Matcher mt = Pattern.compile("\"CSRF_TOKEN\"\\s*,\\s*\"([^\"]+)\"").matcher(m.body);
                if (mt.find()) http.headers.put("CSRF_TOKEN", mt.group(1));
            } catch (IOException ignored) { }
            http.headers.put("Referer", base + "/cgi/url_redirect.cgi?url_name=topmenu");
        }

        private Http.Resp ipmi(String op) throws Exception {
            Http.Resp r = http.post(base + "/cgi/ipmi.cgi", op + "&time_stamp=" + Http.enc(new java.util.Date().toString()), null);
            check(r, "IPMI");
            return r;
        }

        @Override public Power status() throws Exception {
            Matcher m = Pattern.compile("STATUS=\"(\\w+)\"").matcher(ipmi("POWER_INFO.XML=(0%2C0)").body);
            if (!m.find()) return Power.UNKNOWN;
            return "ON".equalsIgnoreCase(m.group(1)) ? Power.ON : Power.OFF;
        }

        @Override public void power(Action a) throws Exception {
            int cmd;
            switch (a) {
                case ON: cmd = 1; break;
                case HARD_OFF: cmd = 0; break;
                case CYCLE: cmd = 2; break;
                case RESET: cmd = 3; break;
                default: cmd = 5; break;
            }
            ipmi("POWER_INFO.XML=(1%2C" + cmd + ")");
        }

        @Override public void logout() {
            try { http.get(base + "/cgi/logout.cgi"); } catch (IOException ignored) { }
        }

        @Override public boolean hasKvm() { return true; }

        @Override public String kvmBootstrapJs() {
            return "(function(){fetch('/cgi/login.cgi',{method:'POST',credentials:'include',"
                    + "headers:{'Content-Type':'application/x-www-form-urlencoded'},"
                    + "body:'name='+encodeURIComponent(" + JSONObject.quote(host.user) + ")+'&pwd='+encodeURIComponent("
                    + JSONObject.quote(host.password) + ")})"
                    + ".then(function(){location.replace('/cgi/url_redirect.cgi?url_name=man_ikvm_html5_bootstrap');},"
                    + "function(e){IPMIdroid.fail(''+e);});})();";
        }

        @Override public String kvmLogoutJs() { return "fetch('/cgi/logout.cgi',{credentials:'include'});"; }
    }

    // ================================================================ Redfish (nur Power)
    static class Redfish extends Bmc {
        String system;

        Redfish(Host h) { super(h); }

        @Override public String typeName() { return "Redfish"; }

        @Override void login() throws Exception {
            http.basicAuth = host.user + ":" + host.password;
            Http.Resp r = http.get(base + "/redfish/v1/Systems");
            if (r.code == 404 || !r.body.trim().startsWith("{")) throw new NotThisType();
            if (r.code == 401 || r.code == 403) throw new BmcException(R.string.err_login_credentials);
            check(r, "Redfish");
            JSONArray m = new JSONObject(r.body).getJSONArray("Members");
            if (m.length() == 0) throw new BmcException(R.string.err_no_system);
            system = m.getJSONObject(0).getString("@odata.id");
        }

        @Override public Power status() throws Exception {
            Http.Resp r = http.get(base + system);
            check(r, "Status");
            String p = new JSONObject(r.body).optString("PowerState");
            if ("On".equalsIgnoreCase(p) || "PoweringOff".equalsIgnoreCase(p)) return Power.ON;
            if ("Off".equalsIgnoreCase(p) || "PoweringOn".equalsIgnoreCase(p)) return Power.OFF;
            return Power.UNKNOWN;
        }

        @Override public void power(Action a) throws Exception {
            String t;
            switch (a) {
                case ON: t = "On"; break;
                case HARD_OFF: t = "ForceOff"; break;
                case CYCLE: t = "PowerCycle"; break;
                case RESET: t = "ForceRestart"; break;
                default: t = "GracefulShutdown"; break;
            }
            Http.Resp r = http.post(base + system + "/Actions/ComputerSystem.Reset",
                    "{\"ResetType\":\"" + t + "\"}", "application/json");
            if (r.code >= 400 && a == Action.CYCLE) {
                // nicht jedes BMC kennt PowerCycle
                r = http.post(base + system + "/Actions/ComputerSystem.Reset", "{\"ResetType\":\"ForceRestart\"}", "application/json");
            }
            check(r, "Power");
        }
    }
}
