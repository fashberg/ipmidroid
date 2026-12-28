# CLAUDE.md

IPMIdroid (`de.ashberg.ipmidroid`) is an Android app for controlling server BMCs: a host list with power status, power
actions, and a remote console with a key bar. AMI MegaRAC gets a **native client** (own KVM protocol and video decoder).
Supermicro X9–X12 (ATEN) falls back to the BMC's HTML5 viewer in a WebView.

## Conventions

- Plain Java, no third-party libraries. compile/target SDK 36, minSdk 30.
- UI texts are string resources: English in `values/` (default), German in `values-de/`. Add every new text to both.
  Code comments are in German; README and this file are in English.
- The project is MIT-licensed, except `Ast2100Decoder.java` (MPL 2.0). Keep its header.
- `PRIVACY.md` (English and German) is linked in the app and on Google Play. Update both languages when the app stores or
  sends anything new.
- `app/src/main/play/` holds the Google Play listing (texts, graphics, release notes) in English and German. Screenshots show
  demo data only. `./publish-play.sh --listing` uploads it, `--app` uploads the bundle to the internal track. Both need
  `play-service-account.json` (not in the repo); without it the publishing tasks are disabled.
- Google Play crops the feature graphic (1024 × 500) to about 16:9 and puts a bookmark icon in the top right corner. Keep
  text and logo at least 110 px away from the left and right edges.
- Never commit real host names, addresses or credentials. Use `example.com` and documentation IP ranges.
- A BMC controls a real server: never send power actions or keystrokes to one without asking. A harmless input test is
  pressing NumLock twice.

## Build and test

- `./build.sh` builds the release APK, `./build.sh debug` the debug APK, `./build.sh install` builds and installs via adb.
  The SDK is taken from `ANDROID_HOME`, default `~/android-sdk`.
- Without `keystore.properties` the release APK is signed with the debug key. The version is in `versions.gradle`.
- `.github/workflows/build.yml` builds a signed APK on every push. A tag `v<versionName>` (must match `versions.gradle`)
  publishes a GitHub release. The app bundle for Google Play is only a workflow artifact (`ipmidroid-aab`); locally it is
  built with `./gradlew bundleRelease`. The key comes from the secrets `SIGNING_KEYSTORE_BASE64` and `SIGNING_PASSWORD`.
- There are no automated tests. `kvm/` (except `KvmView`), `Http` and `CertCheck` compile without Android, so they can be run on a
  desktop JDK against a BMC; only an `org.json` JAR is needed.
- **Dry run** (debug builds only, where `src/debug/AndroidManifest.xml` exports the console): input goes to the log, not
  to the server. Host IDs are in the app's `shared_prefs/hosts.xml`.
  ```sh
  adb shell am start -n de.ashberg.ipmidroid/.KvmActivity --es id <host-id> --ez dryrun true
  adb logcat -s IPMIdroid
  ```
- Web fallback: debug builds enable WebView debugging, so the viewer can be inspected over the DevTools protocol.

## Architecture

- `Host` / `HostStore`: host list in SharedPreferences. Saved passwords are AES-GCM-encrypted with an Android Keystore key
  (`ipmidroid-pw`). Unsaved passwords live only in the process (`Ui.withPassword` asks for them).
- Errors carry codes, not texts: `BmcException` a string resource, `KvmException`/`Msg` an enum (`kvm/` must not depend on
  Android resources). `Ui.msg()` turns them into text.
- `Http`: HttpURLConnection wrapper that keeps cookies per instance.
- `CertCheck`: accepts the certificate the user confirmed (`Host.certPin`, SHA-256), otherwise requires a valid chain and
  host name. Failures are a `CertCheck.Untrusted`; `Ui.trust()` shows the fingerprint, stores the pin and retries. Used by
  `Http` and `Ws`; `WebKvmActivity.onReceivedSslError` follows the same rule. Never add an accept-everything path: Google
  Play rejects it.
- `Bmc`: three BMC families. Type "auto" tries AMI, ATEN, Redfish in this order and stores the result in `host.detected`.
  - **AMI MegaRAC SPX**: `POST /api/session` (form: username, password, certlogin) returns JSON with `CSRFToken` and the
    cookie `QSESSIONID`; later requests send `X-CSRFTOKEN`. Status: `GET /api/chassis-status` (`power_status`). Power:
    `POST /api/actions/power {"power_command":n}` with 0 off, 1 on, 2 cycle, 3 reset, 5 ACPI shutdown.
  - **Supermicro/ATEN**: `POST /cgi/login.cgi` (name, pwd) sets the cookie `SID`; the CSRF token comes from
    `url_redirect.cgi?url_name=topmenu`. `POST /cgi/ipmi.cgi` with `POWER_INFO.XML=(0,0)` reads the status, `(1,n)` acts.
    Untested on real hardware.
  - **Redfish** (power only): first entry of `/redfish/v1/Systems` and `Actions/ComputerSystem.Reset`, Basic auth.
    Untested on real hardware.
- `KvmActivity.start()`: resolves password and type, then opens `KvmActivity` (AMI) or `WebKvmActivity` (ATEN).
- `KeyBar`: key bar of both consoles with latching modifiers (one tap: next key, two: locked, three: off), text entry and
  on-screen keyboard (`KeyInput`). Hardware keys are mapped by position (`KeyMap`). Output goes to a `KeyBar.Sink`:
  USB HID for the native console, `keys.js` for the web console.
- `KvmView`: bitmap with fit and zoom (up to 8×), touchpad mode (own pointer) and direct mode.

## Native AMI client (`kvm/`)

### Session (`AmiKvm`, `Ws`)

After the web login, `GET /api/kvm/token` returns `token`, `session` and `client_ip`. The WebSocket is `wss://<bmc>/kvm`,
subprotocol `binary`, with the `QSESSIONID` cookie. `Ws` is a minimal WebSocket client.

Packets (IVTP) have an 8-byte little-endian header (type u16, length u32, status u16) followed by data. One WebSocket
message may hold several packets or only part of one.

1. ← `0x17` CONNECTION_ALLOWED. Send `0x3A` CONNECTION_COMPLETE (status 1; only if `/api/configuration/project` contains
   `KVM_SESSION_RECONNECT`), `0x12` VALIDATE and `0x06` RESUME.
   VALIDATE has status 1 and 438 bytes: 0, token @1 (129), client IP @130 (65), `domain/username` @195 (129),
   MAC `00-00-00-00-00-00` @324 (49), server IP @373 (65).
2. ← `0x13` VALIDATED. Byte 0: 1 ok, 0 invalid, 2 no permission, 3 invalid reconnect data, 8 not registered.
3. ← `0x35` MEDIA_LICENSE. Send `0x33` (one byte, 02), `0x28`, `0x15` WEB_TOKEN (35 bytes, `session`), `0x22` POWER_STATUS.
4. ← `0x27` ACTIVE_CLIENTS. Send `0x0B` GET_FULL_SCREEN (status 1).
5. While running: `0x39` KEEP_ALIVE every 3 s, `0x3C` FPS_DIFF every 500 ms. To end: `0x08` STOP, then
   `DELETE /api/session`.

**Video** (`0x19`): u16 fragment number (bit 15 marks the last one). The first fragment has an 86-byte header: X @4, Y @6
(u16), JPEGTableSelector @44, AdvanceTableSelector @47, RC4Enable @53, Mode420 @55, CompressSize @69 (u32).

**Keyboard and mouse** (`0x01`): a 32-byte IUSB header plus a HID report. Header: `"IUSB    "`, 1, 0, 0x20, checksum, data
length u32, 0, device, protocol, 0x80, device number, interface, 0, 0, sequence u32, 4×0. The checksum makes the 32 header
bytes add up to 0.
- Keyboard: device 0x30, protocol 0x10, number 2, interface 0; data `[8][modifiers][count][6 keys]` (USB HID usages).
- Mouse: 0x31, 0x20, 2, 1; data `[6][buttons][X u16][Y u16][wheel]`, absolute 0…32767.

**Sharing** (`0x20`, `0x32`), low status byte:
- 1: another session asks for access. Answer with `0x20`, status `1 + (decision << 8)` and the received data
  (0 full, 2 view only, 1 deny).
- 2: we are waiting for approval.
- 4: the answer to us, in the high byte: 0/3 full, 2/6 view only, 7 the old session is reconnecting (view only), 1/8 denied.

Only the master session may type. If a console ends without logging off (process killed, app reinstalled), the BMC keeps
the old session as master until it expires, and new sessions can only watch. Close the console with ✕ or Back before
reinstalling. `GET /api/settings/service-sessions?service_id=2` lists KVM sessions,
`DELETE /api/settings/service-sessions/<id>` ends one.

### Video decoder (`Ast2100Decoder`)

A Java port of Kevin Kelley's AST2100 decoder (`core/ast2100/` in his noVNC fork). The bitstream consists of little-endian
32-bit words, MSB first. Each block starts with a 4-bit control code:

| Code | Meaning |
|---|---|
| 0, 8 | DCT block |
| 4, 0xC | DCT block with the advance table |
| 2, 0xA | Refinement: difference added to the stored YCbCr values |
| 5–7, 0xD–0xF | VQ block with 1, 2 or 4 colours |
| 9 | End of frame |

Codes with bit 3 set (except 9) are followed by a block position (x, y, 8 bits each).

- Refinement is the second pass of the AST2500 after the picture has settled. It uses the advance table without the +128
  offset. It is not in the original decoder and was found empirically.
- The IDCT is floating point on purpose: the original fixed-point version loses thin strokes in text.
- YCbCr to RGB uses the studio range (Y 16–235). With that, the quantisation table `[JPEGTableSelector]` needs no extra
  scaling.
- Checked on a real BMC with one quality setting only (4/7, 4:4:4, VQ mode). RC4-encrypted video is not supported.

## Web fallback (`WebKvmActivity`, `assets/keys.js`)

`IPMIK.key/hold/text/backspace` are called through `evaluateJavascript`, which bypasses the BMC's CSP. ATEN viewers get
synthetic keyboard events. `keys.js` can also drive the AMI viewer, which the app no longer uses by default. Its pitfalls:

- The login must happen inside the WebView: it loads `/ipmidroid-start`, then `kvmBootstrapJs()` fills `sessionStorage` and
  opens `/viewer.html`.
- `features` must come from `/api/configuration/project`, otherwise the BMC reports
  "Invalid Session Information To Reconnect".
- The viewer's own keyboard layout may differ and lacks `<>|`. `keys.js` therefore always sends "A" for non-modifier keys
  and replaces 0x04 in the finished report with the wanted HID code.
