package de.ashberg.ipmidroid.kvm;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

// Bild der Fernkonsole mit Zoom/Verschieben und Touch-Maus.
// Touchpad-Modus (Standard, wie Guacamole): eigener Zeiger; ein Finger bewegt ihn, Tippen = Linksklick,
//   zwei Finger tippen = Rechtsklick, Finger kurz still halten (Vibration) dann ziehen = Ziehen mit linker Taste,
//   zwei Finger ziehen = Scrollrad, zwei Finger spreizen = Zoom; die Ansicht folgt dem Zeiger.
// Direkt-Modus: Tippen = Klick an der Stelle, Ziehen = Ziehen, lange halten = Rechtsklick,
//   zwei Finger = verschieben/zoomen.
public final class KvmView extends View {
    public interface Mouse {
        void mouse(int buttons, int x, int y, int wheel);   // Serverkoordinaten
    }

    private Bitmap bmp;
    private final Object bmpLock = new Object();
    private Mouse mouse;
    public boolean touchpad = true;

    // Ansicht: Bildpunkt (bx,by) erscheint bei (ox + bx*s, oy + by*s)
    private float zoom = 1f;         // 1 = ganzes Bild eingepasst
    private float panX, panY;        // Verschiebung relativ zur eingepassten Lage (Bildschirmpunkte)
    private float cx = -1, cy;       // Zeiger in Serverkoordinaten (Touchpad)

    private final ScaleGestureDetector scale;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint cursorFill = new Paint(Paint.ANTI_ALIAS_FLAG), cursorLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();

    public KvmView(Context c) {
        super(c);
        setBackgroundColor(Color.BLACK);
        cursorFill.setColor(Color.WHITE);
        cursorLine.setColor(Color.BLACK);
        cursorLine.setStyle(Paint.Style.STROKE);
        cursorLine.setStrokeWidth(1.5f * getResources().getDisplayMetrics().density);
        float d = getResources().getDisplayMetrics().density;
        arrow.moveTo(0, 0);
        arrow.lineTo(0, 17 * d);
        arrow.lineTo(4.5f * d, 13 * d);
        arrow.lineTo(8 * d, 20 * d);
        arrow.lineTo(10.5f * d, 19 * d);
        arrow.lineTo(7 * d, 12 * d);
        arrow.lineTo(12.5f * d, 12 * d);
        arrow.close();
        scale = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector g) {
                zoomAt(g.getScaleFactor(), g.getFocusX(), g.getFocusY());
                scaling = true;
                return true;
            }
        });
    }

    public void setMouse(Mouse m) { mouse = m; }

    // ------------------------------------------------------------ Bild
    /** Größe des Serverbildes (aus beliebigem Thread). */
    public void resize(int w, int hgt) {
        synchronized (bmpLock) {
            if (bmp == null || bmp.getWidth() != w || bmp.getHeight() != hgt) {
                bmp = Bitmap.createBitmap(w, hgt, Bitmap.Config.ARGB_8888);
                bmp.eraseColor(Color.BLACK);
            }
        }
        h.post(() -> { if (cx < 0) { cx = w / 2f; cy = hgt / 2f; } invalidate(); });
    }

    /** geänderten Bereich aus dem Framebuffer übernehmen (aus dem Netzwerk-Thread). */
    public void update(int[] fb, int fw, int x0, int y0, int x1, int y1) {
        synchronized (bmpLock) {
            if (bmp == null || bmp.getWidth() != fw) return;
            x1 = Math.min(x1, bmp.getWidth());
            y1 = Math.min(y1, bmp.getHeight());
            if (x1 <= x0 || y1 <= y0) return;
            bmp.setPixels(fb, y0 * fw + x0, fw, x0, y0, x1 - x0, y1 - y0);
        }
        postInvalidate();
    }

    private float fit() {
        if (bmp == null || getWidth() == 0) return 1;
        return Math.min(getWidth() / (float) bmp.getWidth(), getHeight() / (float) bmp.getHeight());
    }

    private float s() { return fit() * zoom; }

    private float ox() { return (getWidth() - bmp.getWidth() * s()) / 2f + panX; }

    private float oy() { return (getHeight() - bmp.getHeight() * s()) / 2f + panY; }

    private void clampPan() {
        if (bmp == null) return;
        float s = s(), w = bmp.getWidth() * s, hh = bmp.getHeight() * s;
        float mx = Math.max(0, (w - getWidth()) / 2f), my = Math.max(0, (hh - getHeight()) / 2f);
        panX = Math.max(-mx, Math.min(mx, panX));
        panY = Math.max(-my, Math.min(my, panY));
    }

    private void zoomAt(float f, float fx, float fy) {
        if (bmp == null) return;
        float old = s();
        float bx = (fx - ox()) / old, by = (fy - oy()) / old;
        zoom = Math.max(1f, Math.min(8f, zoom * f));
        float ns = s();
        // Punkt unter den Fingern festhalten
        panX += fx - (ox() + bx * ns);
        panY += fy - (oy() + by * ns);
        clampPan();
        invalidate();
    }

    public void resetZoom() {
        zoom = 1;
        panX = panY = 0;
        invalidate();
    }

    // im Touchpad-Modus: Ansicht so verschieben, dass der Zeiger sichtbar bleibt
    private void follow() {
        if (bmp == null || zoom <= 1.01f) return;
        float s = s(), px = ox() + cx * s, py = oy() + cy * s, m = 40 * getResources().getDisplayMetrics().density;
        if (px < m) panX += m - px;
        if (px > getWidth() - m) panX -= px - (getWidth() - m);
        if (py < m) panY += m - py;
        if (py > getHeight() - m) panY -= py - (getHeight() - m);
        clampPan();
    }

    @Override protected void onSizeChanged(int w, int hh, int ow, int oh) { clampPan(); }

    @Override protected void onDraw(Canvas c) {
        synchronized (bmpLock) {
            if (bmp == null) return;
            float s = s(), x = ox(), y = oy();
            c.save();
            c.translate(x, y);
            c.scale(s, s);
            paint.setFilterBitmap(s < 1.5f);
            c.drawBitmap(bmp, 0, 0, paint);
            c.restore();
            if (touchpad && cx >= 0) {
                c.save();
                c.translate(x + cx * s, y + cy * s);
                c.drawPath(arrow, cursorFill);
                c.drawPath(arrow, cursorLine);
                c.restore();
            }
        }
    }

    // ------------------------------------------------------------ Touch
    private boolean scaling, multi, moved, dragging, longFired;
    private int maxPointers;
    private float lastX, lastY, downX, downY, lastMidX, lastMidY, scrollAcc;
    private long downTime;
    private int buttons;
    private final Runnable longPress = () -> {
        if (moved || multi) return;
        longFired = true;
        performHapticFeedback(HAPTIC_FEEDBACK_ENABLED);
        if (touchpad) { dragging = true; send(1, 0); }                  // Ziehen beginnt
        else { int[] p = toServer(downX, downY); sendAt(2, p); sendAt(0, p); }   // Rechtsklick
    };

    private int[] toServer(float x, float y) {
        float s = s();
        int bx = (int) ((x - ox()) / s), by = (int) ((y - oy()) / s);
        return new int[]{Math.max(0, Math.min(bmp.getWidth() - 1, bx)), Math.max(0, Math.min(bmp.getHeight() - 1, by))};
    }

    private void sendAt(int b, int[] p) {
        buttons = b;
        cx = p[0];
        cy = p[1];
        if (mouse != null) mouse.mouse(b, p[0], p[1], 0);
    }

    private void send(int b, int wheel) {
        buttons = b;
        if (mouse != null && cx >= 0) mouse.mouse(b, Math.round(cx), Math.round(cy), wheel);
    }

    @SuppressLint("ClickableViewAccessibility")   // Mausfläche: ein Klick ohne Position ergibt hier keinen Sinn
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (bmp == null) return true;
        scale.onTouchEvent(e);
        int act = e.getActionMasked();
        float slop = 10 * getResources().getDisplayMetrics().density;
        switch (act) {
            case MotionEvent.ACTION_DOWN:
                scaling = multi = moved = dragging = longFired = false;
                maxPointers = 1;
                scrollAcc = 0;
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                downTime = e.getEventTime();
                h.postDelayed(longPress, touchpad ? 600 : 550);
                if (!touchpad) { int[] p = toServer(downX, downY); cx = p[0]; cy = p[1]; if (mouse != null) mouse.mouse(0, p[0], p[1], 0); }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                multi = true;
                maxPointers = Math.max(maxPointers, e.getPointerCount());
                h.removeCallbacks(longPress);
                if (dragging) { send(0, 0); dragging = false; }
                lastMidX = mid(e, true);
                lastMidY = mid(e, false);
                break;
            case MotionEvent.ACTION_MOVE:
                if (multi) {
                    float mx = mid(e, true), my = mid(e, false);
                    float dx = mx - lastMidX, dy = my - lastMidY;
                    lastMidX = mx;
                    lastMidY = my;
                    if (Math.abs(mx - downX) > slop || Math.abs(my - downY) > slop) moved = true;
                    if (touchpad && !scaling) {
                        // zwei Finger ziehen = Scrollrad
                        scrollAcc += dy;
                        float step = 30 * getResources().getDisplayMetrics().density;
                        while (Math.abs(scrollAcc) >= step) {
                            int w = scrollAcc > 0 ? 1 : -1;
                            send(buttons, w);
                            scrollAcc -= w * step;
                        }
                    } else {
                        panX += dx;
                        panY += dy;
                        clampPan();
                        invalidate();
                    }
                    break;
                }
                float x = e.getX(), y = e.getY();
                if (!moved && Math.hypot(x - downX, y - downY) > slop) {
                    moved = true;
                    if (!longFired) h.removeCallbacks(longPress);
                    if (!touchpad && !longFired) { int[] p = toServer(downX, downY); sendAt(1, p); dragging = true; }
                }
                if (moved) {
                    if (touchpad) {
                        float sp = 1.0f / Math.max(0.25f, s()) * 1.2f;    // Fingerweg in Bildpunkte
                        cx = Math.max(0, Math.min(bmp.getWidth() - 1, cx + (x - lastX) * sp));
                        cy = Math.max(0, Math.min(bmp.getHeight() - 1, cy + (y - lastY) * sp));
                        send(buttons, 0);
                        follow();
                    } else if (dragging) {
                        sendAt(1, toServer(x, y));
                    }
                    invalidate();
                }
                lastX = x;
                lastY = y;
                break;
            case MotionEvent.ACTION_UP:
                h.removeCallbacks(longPress);
                if (multi) {
                    // zwei Finger kurz getippt = Rechtsklick (Touchpad); drei = Mitte
                    if (touchpad && !moved && !scaling && e.getEventTime() - downTime < 400) {
                        int b = maxPointers >= 3 ? 4 : 2;
                        send(b, 0);
                        send(0, 0);
                    }
                } else if (dragging) {
                    if (touchpad) send(0, 0); else sendAt(0, toServer(e.getX(), e.getY()));
                } else if (!moved && !longFired) {
                    if (touchpad) { send(1, 0); send(0, 0); }
                    else { int[] p = toServer(e.getX(), e.getY()); sendAt(1, p); sendAt(0, p); }
                }
                dragging = false;
                invalidate();
                break;
            case MotionEvent.ACTION_CANCEL:
                h.removeCallbacks(longPress);
                if (dragging) send(0, 0);
                dragging = false;
                break;
            default:
                break;
        }
        return true;
    }

    private static float mid(MotionEvent e, boolean x) {
        float s = 0;
        int n = e.getPointerCount();
        for (int i = 0; i < n; i++) s += x ? e.getX(i) : e.getY(i);
        return s / n;
    }
}
