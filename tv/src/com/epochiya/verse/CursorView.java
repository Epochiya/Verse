package com.epochiya.verse;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.WebView;

/**
 * The on-screen pointer for browsing with a TV remote. Arrows move it (faster the longer you hold),
 * OK taps where it points, and pushing against the top or bottom edge scrolls the page.
 */
final class CursorView extends View {
    private static final float BASE_STEP_DP = 7f, MAX_STEP_DP = 34f;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();
    private final float density;
    private float x = -1, y = -1;
    private long holdStart;
    private int heldKey;
    private float speed = 1f;
    private boolean pressed;

    CursorView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        fill.setColor(Color.WHITE);
        fill.setShadowLayer(5 * density, 0, 2 * density, 0x99000000);
        stroke.setColor(0xFF0F0F14);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.6f * density);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(3 * density);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        float s = density * 1.25f;
        arrow.moveTo(0, 0);
        arrow.lineTo(16 * s, 10 * s);
        arrow.lineTo(9 * s, 11.5f * s);
        arrow.lineTo(13 * s, 19 * s);
        arrow.lineTo(10 * s, 20.5f * s);
        arrow.lineTo(6.2f * s, 13 * s);
        arrow.lineTo(0, 17.5f * s);
        arrow.close();
    }

    void setAccent(int color) {
        ring.setColor(color);
    }

    void setSpeed(float speed) {
        this.speed = speed;
    }

    float x() {
        return x;
    }

    float y() {
        return y;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (x < 0) {
            x = w / 2f;
            y = h / 2f;
        }
        x = Math.min(x, w - 1);
        y = Math.min(y, h - 1);
    }

    /** Returns the amount the page should scroll vertically (pointer pushed against an edge). */
    float moveByKey(int dx, int dy, int keyCode, boolean repeat) {
        long now = SystemClock.uptimeMillis();
        if (!repeat || keyCode != heldKey) {
            heldKey = keyCode;
            holdStart = now;
        }
        float held = Math.min(1f, (now - holdStart) / 900f);
        float step = (BASE_STEP_DP + (MAX_STEP_DP - BASE_STEP_DP) * held * held) * density * speed;
        return moveBy(dx * step, dy * step);
    }

    float moveBy(float dx, float dy) {
        float nx = x + dx, ny = y + dy;
        float scroll = 0;
        if (ny < 0) {
            scroll = ny;
            ny = 0;
        } else if (ny > getHeight() - 1) {
            scroll = ny - (getHeight() - 1);
            ny = getHeight() - 1;
        }
        x = Math.max(0, Math.min(getWidth() - 1, nx));
        y = ny;
        invalidate();
        return scroll;
    }

    /** Sends a real tap to the page at the pointer (with a hover first so menus open). */
    void tap(WebView web, boolean down) {
        long now = SystemClock.uptimeMillis();
        pressed = down;
        invalidate();
        MotionEvent e = MotionEvent.obtain(now, now, down ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_UP, x, y, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        web.dispatchTouchEvent(e);
        e.recycle();
    }

    void hover(WebView web) {
        long now = SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, x, y, 0);
        e.setSource(InputDevice.SOURCE_MOUSE);
        web.dispatchGenericMotionEvent(e);
        e.recycle();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (x < 0) return;
        canvas.save();
        canvas.translate(x, y);
        if (pressed) canvas.drawCircle(0, 0, 14 * density, ring);
        canvas.drawPath(arrow, fill);
        canvas.drawPath(arrow, stroke);
        canvas.restore();
    }
}
