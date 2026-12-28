# Methoden der JS-Brücke werden nur aus JavaScript aufgerufen – nicht umbenennen/entfernen
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
