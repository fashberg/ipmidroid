// IPMIdroid: Tasten in den HTML5-Viewer des BMC einspeisen.
// AMI MegaRAC: direkt über die globalen Objekte des Viewers (usbkbdmsg + _video.sock), so wie dessen eigenes
// Strg+Alt+Entf-Menü. Sonst (Supermicro/ATEN u. a.): synthetische keydown/keypress/keyup-Ereignisse mit keyCode.
// Text wird über Tastenpositionen getippt (US-Positionen, Zeichen je nach Belegung des Zielsystems: us | de).
(function () {
  if (window.IPMIK) return;

  // Name -> [keyCode, location, code, key]
  var K = {
    CtrlL: [17, 1, "ControlLeft", "Control"], CtrlR: [17, 2, "ControlRight", "Control"],
    AltL: [18, 1, "AltLeft", "Alt"], AltGr: [18, 2, "AltRight", "AltGraph"],
    ShiftL: [16, 1, "ShiftLeft", "Shift"], ShiftR: [16, 2, "ShiftRight", "Shift"],
    WinL: [91, 1, "MetaLeft", "Meta"], WinR: [92, 2, "MetaRight", "Meta"],
    Escape: [27, 0, "Escape", "Escape"], Tab: [9, 0, "Tab", "Tab"], Enter: [13, 0, "Enter", "Enter"],
    Backspace: [8, 0, "Backspace", "Backspace"], Delete: [46, 0, "Delete", "Delete"], Insert: [45, 0, "Insert", "Insert"],
    Home: [36, 0, "Home", "Home"], End: [35, 0, "End", "End"], PageUp: [33, 0, "PageUp", "PageUp"],
    PageDown: [34, 0, "PageDown", "PageDown"], Left: [37, 0, "ArrowLeft", "ArrowLeft"], Up: [38, 0, "ArrowUp", "ArrowUp"],
    Right: [39, 0, "ArrowRight", "ArrowRight"], Down: [40, 0, "ArrowDown", "ArrowDown"], Space: [32, 0, "Space", " "],
    PrintScreen: [44, 0, "PrintScreen", "PrintScreen"], Pause: [19, 0, "Pause", "Pause"], Menu: [93, 0, "ContextMenu", "ContextMenu"],
    CapsLock: [20, 0, "CapsLock", "CapsLock"], NumLock: [144, 3, "NumLock", "NumLock"], ScrollLock: [145, 0, "ScrollLock", "ScrollLock"],
    Minus: [189, 0, "Minus", "-"], Equal: [187, 0, "Equal", "="], BracketLeft: [219, 0, "BracketLeft", "["],
    BracketRight: [221, 0, "BracketRight", "]"], Backslash: [220, 0, "Backslash", "\\"], Semicolon: [186, 0, "Semicolon", ";"],
    Quote: [222, 0, "Quote", "'"], Backquote: [192, 0, "Backquote", "`"], Comma: [188, 0, "Comma", ","],
    Period: [190, 0, "Period", "."], Slash: [191, 0, "Slash", "/"], IntlBackslash: [226, 0, "IntlBackslash", "<"]
  };
  var i;
  for (i = 1; i <= 12; i++) K["F" + i] = [111 + i, 0, "F" + i, "F" + i];
  for (i = 0; i < 26; i++) { var c = String.fromCharCode(97 + i); K["Key" + c.toUpperCase()] = [65 + i, 0, "Key" + c.toUpperCase(), c]; }
  for (i = 0; i < 10; i++) K["Digit" + i] = [48 + i, 0, "Digit" + i, "" + i];

  // Zeichen -> [Taste, Modifier ("" | "s" Shift | "g" AltGr), tot (Akzent: danach Leertaste)]
  function letters(map, swapYZ) {
    for (var i = 0; i < 26; i++) {
      var c = String.fromCharCode(97 + i), k = "Key" + c.toUpperCase();
      if (swapYZ && c === "y") k = "KeyZ"; else if (swapYZ && c === "z") k = "KeyY";
      map[c] = [k, ""]; map[c.toUpperCase()] = [k, "s"];
    }
    for (i = 0; i < 10; i++) map["" + i] = ["Digit" + i, ""];
    map[" "] = ["Space", ""];
    return map;
  }
  function add(map, keys, chars, mod, dead) {
    for (var i = 0; i < chars.length; i++) if (chars[i] !== " ") map[chars[i]] = [keys[i], mod, dead];
  }
  var D = ["Digit1", "Digit2", "Digit3", "Digit4", "Digit5", "Digit6", "Digit7", "Digit8", "Digit9", "Digit0"];
  var US = letters({}, false);
  add(US, D, "!@#$%^&*()", "s");
  add(US, ["Minus", "Equal", "BracketLeft", "BracketRight", "Backslash", "Semicolon", "Quote", "Backquote", "Comma", "Period", "Slash"], "-=[]\\;'`,./", "");
  add(US, ["Minus", "Equal", "BracketLeft", "BracketRight", "Backslash", "Semicolon", "Quote", "Backquote", "Comma", "Period", "Slash"], "_+{}|:\"~<>?", "s");
  var DE = letters({}, true);
  add(DE, D, "!\"§$%&/()=", "s");
  add(DE, ["Digit2", "Digit3", "Digit7", "Digit8", "Digit9", "Digit0", "Minus", "BracketRight", "KeyQ", "KeyE", "KeyM", "IntlBackslash"], "²³{[]}\\~@€µ|", "g");
  add(DE, ["Minus", "BracketLeft", "BracketRight", "Semicolon", "Quote", "Backslash", "Comma", "Period", "Slash", "IntlBackslash"], "ßü+öä#,.-<", "");
  add(DE, ["Minus", "BracketLeft", "BracketRight", "Semicolon", "Quote", "Backslash", "Comma", "Period", "Slash", "IntlBackslash", "Backquote"], "?Ü*ÖÄ';:_>°", "s");
  add(DE, ["Backquote", "Equal"], "^´", "", true);
  add(DE, ["Equal"], "`", "s", true);
  var LAYOUTS = { us: US, de: DE };
  var MODKEY = { CtrlL: 1, CtrlR: 1, AltL: 1, AltGr: 1, ShiftL: 1, ShiftR: 1, WinL: 1, WinR: 1 };

  // ---------------------------------------------------------------- Backends
  var held = {};   // gedrückte Modifier für synthetische Ereignisse

  function ami() {
    return typeof window.usbkbdmsg !== "undefined" && window.usbkbdmsg && window._video && window._video.sock;
  }

  // HID-Usage-Codes (USB-Tastatur, Tastenposition) für AMI
  var HID = {
    Escape: 0x29, Tab: 0x2b, Enter: 0x28, Backspace: 0x2a, Delete: 0x4c, Insert: 0x49, Home: 0x4a, End: 0x4d,
    PageUp: 0x4b, PageDown: 0x4e, Left: 0x50, Up: 0x52, Right: 0x4f, Down: 0x51, Space: 0x2c, PrintScreen: 0x46,
    Pause: 0x48, Menu: 0x65, CapsLock: 0x39, NumLock: 0x53, ScrollLock: 0x47, Minus: 0x2d, Equal: 0x2e,
    BracketLeft: 0x2f, BracketRight: 0x30, Backslash: 0x31, Semicolon: 0x33, Quote: 0x34, Backquote: 0x35,
    Comma: 0x36, Period: 0x37, Slash: 0x38, IntlBackslash: 0x64
  };
  for (i = 1; i <= 12; i++) HID["F" + i] = 0x39 + i;
  for (i = 0; i < 26; i++) HID["Key" + String.fromCharCode(65 + i)] = 0x04 + i;
  for (i = 1; i <= 9; i++) HID["Digit" + i] = 0x1d + i;
  HID.Digit0 = 0x27;
  var amiDown = null;   // gerade gedrückte Nicht-Modifier-Taste (der Viewer bekommt immer nur "A")

  function amiLoc(l) {
    var u = window.usbkbd || {};
    if (l === 1) return u.KEY_LOCATION_LEFT !== undefined ? u.KEY_LOCATION_LEFT : 1;
    if (l === 2) return u.KEY_LOCATION_RIGHT !== undefined ? u.KEY_LOCATION_RIGHT : 2;
    if (l === 3) return u.KEY_LOCATION_NUMPAD !== undefined ? u.KEY_LOCATION_NUMPAD : 3;
    return u.KEY_LOCATION_STANDARD !== undefined ? u.KEY_LOCATION_STANDARD : 0;
  }

  function target() {
    var a = document.activeElement;
    if (a && a !== document.body && a !== document.documentElement) return a;
    return document.querySelector("#kvm_textbox, textarea, canvas") || document;
  }

  function synth(type, k, down) {
    var ev = new KeyboardEvent(type, {
      key: k[3], code: k[2], location: k[1], bubbles: true, cancelable: true,
      ctrlKey: !!(held.CtrlL || held.CtrlR), altKey: !!held.AltL, shiftKey: !!(held.ShiftL || held.ShiftR),
      metaKey: !!(held.WinL || held.WinR)
    });
    var kc = type === "keypress" ? (k[3].length === 1 ? k[3].charCodeAt(0) : 0) : k[0];
    try {
      Object.defineProperty(ev, "keyCode", { get: function () { return kc; } });
      Object.defineProperty(ev, "which", { get: function () { return kc; } });
      Object.defineProperty(ev, "charCode", { get: function () { return type === "keypress" ? kc : 0; } });
    } catch (e) { /* egal */ }
    target().dispatchEvent(ev);
  }

  function raw(name, down) {
    var k = K[name];
    if (!k) return;
    if (ami()) {
      // Modifier gehen als keyCode an den Tastaturprozessor des Viewers. Alle anderen Tasten als "A" (keyCode 65,
      // in jeder Viewer-Sprache HID 0x04) und im fertigen Report wird 0x04 durch den gewünschten HID-Code ersetzt:
      // so ist egal, ob der Viewer auf US/DE/JP steht, und auch <>| (0x64, kennt der Viewer nicht) geht.
      // Die IUSB-Prüfsumme deckt nur den Header ab, die Nutzdaten ab Byte 40 nicht.
      var mod = MODKEY[name], code = HID[name];
      if (!mod && !code) return;
      if (!mod && down && amiDown && amiDown !== name) raw(amiDown, false);   // immer nur eine Taste gleichzeitig
      if (!mod && !down && amiDown !== name) return;
      try { window.usbkbdmsg.set(mod ? k[0] : 65, amiLoc(mod ? k[1] : 0), down); } catch (e) { return; }
      if (!mod) amiDown = down ? name : null;
      var r = window.usbkbdmsg.report();
      if (!mod && down) {
        var b = new Uint8Array(r.buffer);
        for (var j = 42; j < b.length; j++) if (b[j] === 0x04) b[j] = code;
      }
      window._video.sock.send(r.buffer);
      return;
    }
    if (MODKEY[name]) held[name] = down;
    synth(down ? "keydown" : "keyup", k, down);
    if (down && !MODKEY[name] && k[3].length === 1) synth("keypress", k, down);
  }

  // Taste mit Modifiern: Modifier runter, Taste runter/hoch, Modifier hoch (umgekehrte Reihenfolge)
  function key(name, mods) {
    mods = (mods || []).filter(function (m) { return m !== name; });
    var i;
    for (i = 0; i < mods.length; i++) raw(mods[i], true);
    raw(name, true); raw(name, false);
    for (i = mods.length - 1; i >= 0; i--) raw(mods[i], false);
  }

  function typeChar(ch, layout, mods) {
    if (ch === "\n" || ch === "\r") return key("Enter", mods);
    if (ch === "\t") return key("Tab", mods);
    var e = (LAYOUTS[layout] || US)[ch];
    if (!e) return false;
    var m = (mods || []).slice();
    if (e[1] === "s" && m.indexOf("ShiftL") < 0) m.push("ShiftL");
    if (e[1] === "g" && m.indexOf("AltGr") < 0) m.push("AltGr");
    key(e[0], m);
    if (e[2]) key("Space");   // Akzent-Taste: mit Leertaste das Zeichen selbst
    return true;
  }

  window.IPMIK = {
    backend: function () { return ami() ? "ami" : "events"; },
    // AMI: nur der Master darf tippen (sonst ist die Sitzung reine Ansicht)
    viewOnly: function () { return !!(ami() && window.master === false); },
    key: function (name, mods) { key(name, mods); },
    hold: function (name, down) { raw(name, down); },
    text: function (s, layout, mods) {
      var bad = "";
      s = String(s).replace(/\r\n?/g, "\n");
      for (var i = 0; i < s.length; i++) if (typeChar(s[i], layout, mods) === false) bad += s[i];
      return bad;
    },
    backspace: function (n) { for (var i = 0; i < n; i++) key("Backspace"); }
  };
})();
