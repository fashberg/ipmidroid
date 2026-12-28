# IPMIdroid

**Your server's remote console, on your phone.** IPMIdroid is an Android client for server BMCs (IPMI, iKVM, Redfish). Check whether a machine is running, switch it on or off, and open its screen with keyboard and mouse, even when the operating system is down.

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=de.ashberg.ipmidroid"><img src="docs/google-play-badge.png" width="240" alt="Get it on Google Play"></a>
  <br>
  or download the <a href="https://github.com/fashberg/ipmidroid/releases/latest">APK from GitHub</a>. Both have the same signature, so you can switch at any time.
</p>

<p align="center">
  <img src="docs/console.png" width="640" alt="Remote console of a Linux server with the key bar at the bottom">
</p>
<p align="center">
  <img src="docs/hosts.png" width="320" alt="Host list with the power status of four servers">
</p>

<p align="center"><sub>Demo data. The app is available in English and German.</sub></p>

## Features

- **Native console for AMI MegaRAC.** The app speaks the KVM protocol itself and decodes the video on the device. No Java applet, no browser.
- **Power control:** on, ACPI shutdown, hard off, reset and power cycle. Everything except switching on asks for confirmation first.
- **All your hosts in one list**, each with its power status. The BMC type is detected automatically.
- **A key bar made for servers:** Ctrl+Alt+Del, Esc, F1 to F12, arrows and more. Ctrl, Alt, AltGr, Shift and Win latch: tap once for the next key, twice to lock.
- **Three ways to type:** the on-screen keyboard, a USB or Bluetooth keyboard, or a whole block of text at once. US and German layouts on the server side.
- **Touch as a mouse:** touchpad mode with its own pointer, or direct tapping. Pinch to zoom up to 8×.
- **Small and private.** No third-party libraries, no ads, no tracking. The app only talks to the BMCs you add. See the [privacy policy](PRIVACY.md).

## Supported hardware

| BMC | Power | Console | Status |
|---|---|---|---|
| AMI MegaRAC SPX (ASUS ASMB, Supermicro X13/H13, Gigabyte and others) | yes | native | Tested on one board: ASUS ASMB10-iKVM |
| Supermicro X9 to X12 (ATEN) | yes | the BMC's HTML5 viewer in a WebView | Implemented, not tested on real hardware. |
| Other BMCs with Redfish | yes | no | Implemented, not tested on real hardware |

Reports about other boards are welcome. Please include the board, the BMC firmware version and the error message.

The native decoder does not support RC4-encrypted video, and only one video quality setting has been checked against a real BMC.

## Security

- **TLS certificates are checked**, against the system CAs and any CA you installed on the device yourself. Most BMCs use a self-signed certificate: the app then shows its SHA-256 fingerprint and asks once whether you trust it, before it sends your password. From then on it accepts only that certificate and warns you if it changes. Even so, never expose a BMC to the internet.
- **Saved passwords** are encrypted with AES-GCM, using a key from the Android Keystore. If you choose not to save a password, it is kept in memory only.

## Download

IPMIdroid is on [Google Play](https://play.google.com/store/apps/details?id=de.ashberg.ipmidroid). Signed APKs are on the [releases page](https://github.com/fashberg/ipmidroid/releases). Every push is also built under [Actions](https://github.com/fashberg/ipmidroid/actions) (GitHub login required).

## Build it

You need a JDK (17 or newer) and Android SDK 36. The app runs on Android 11 and up.

```sh
./gradlew assembleRelease    # APK in app/build/outputs/apk/release
```

Without a `keystore.properties` file, the release APK is signed with your local debug key. To use your own key, create that file with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`.

Architecture and protocol details are in [CLAUDE.md](CLAUDE.md). Comments in the source code are in German.

## Credits

The video decoder is a Java port of the AST2100 decoder that [Kevin Kelley](https://github.com/kelleyk/noVNC/tree/bmc-support/core/ast2100) wrote for his noVNC fork. Thank you!

## License

IPMIdroid is released under the [MIT License](LICENSE), with one exception: [`Ast2100Decoder.java`](app/src/main/java/de/ashberg/ipmidroid/kvm/Ast2100Decoder.java) is derived from noVNC code and stays under the [Mozilla Public License 2.0](LICENSES/MPL-2.0.txt).

## Disclaimer

IPMIdroid is an independent project. It is not affiliated with or endorsed by AMI, ASPEED, ASUS, ATEN, Gigabyte, Intel or Supermicro. Product names and trademarks belong to their owners. Google Play and the Google Play logo are trademarks of Google LLC. Power actions and keystrokes reach real servers: use the app at your own risk.

---

Made by [Folke Ashberg](https://www.ashberg.de)
