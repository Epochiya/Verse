package com.epochiya.verse.remote;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** Touchpad for Verse's pointer: drag to move, tap to click, two fingers to scroll, two-finger tap to go back. */
final class PadView extends View {
    private static final long TAP_MS = 250;

    private final VerseLink link;
    private final float density, slop;
    private final Paint surface = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dots = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private float lastX, lastY, startX, startY, touchX = -1, touchY = -1;
    private long downTime, lastMove;
    private int maxPointers;
    private boolean moved;

    PadView(Context c, VerseLink link, int surfaceColor, int accent) {
        super(c);
        this.link = link;
        density = c.getResources().getDisplayMetrics().density;
        slop = 8 * density;
        surface.setColor(surfaceColor);
        dots.setColor(0x14FFFFFF);
        glow.setColor(accent);
        glow.setAlpha(60);
        hint.setColor(0xFF9A97A8);
        hint.setTextAlign(Paint.Align.CENTER);
        hint.setTextSize(13 * density);
        setContentDescription("Touchpad for the pointer in Verse");
    }

    @Override
    protected void onDraw(Canvas canvas) {
        bounds.set(0, 0, getWidth(), getHeight());
        canvas.drawRoundRect(bounds, 28 * density, 28 * density, surface);
        float step = 22 * density;
        for (float x = step; x < getWidth(); x += step) {
            for (float y = step; y < getHeight(); y += step) canvas.drawCircle(x, y, 1.2f * density, dots);
        }
        if (touchX >= 0) canvas.drawCircle(touchX, touchY, 34 * density, glow);
        else canvas.drawText("Drag to point · tap to click · two fingers scroll", getWidth() / 2f, getHeight() - 22 * density, hint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downTime = lastMove = SystemClock.uptimeMillis();
                startX = lastX = x;
                startY = lastY = y;
                moved = false;
                maxPointers = 1;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                maxPointers = Math.max(maxPointers, e.getPointerCount());
                lastY = avgY(e);
                break;
            case MotionEvent.ACTION_MOVE:
                if (e.getPointerCount() >= 2) {
                    float ay = avgY(e);
                    link.scroll(-(ay - lastY) * 2.2f);
                    lastY = ay;
                    moved = true;
                    break;
                }
                if (Math.hypot(x - startX, y - startY) > slop) moved = true;
                long now = SystemClock.uptimeMillis();
                float dx = x - lastX, dy = y - lastY;
                float speed = (float) Math.hypot(dx, dy) / Math.max(1, now - lastMove) / density;
                float gain = 1.3f * (0.9f + Math.min(speed, 3f) * 0.8f);
                if (moved) link.move(dx * gain, dy * gain);
                lastX = x;
                lastY = y;
                lastMove = now;
                break;
            case MotionEvent.ACTION_UP:
                if (!moved && SystemClock.uptimeMillis() - downTime < TAP_MS + 200) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    if (maxPointers >= 2) link.nav("back");
                    else link.click();
                }
                touchX = touchY = -1;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                touchX = touchY = -1;
                invalidate();
                return true;
            default:
                break;
        }
        touchX = x;
        touchY = y;
        invalidate();
        return true;
    }

    private static float avgY(MotionEvent e) {
        float s = 0;
        for (int i = 0; i < e.getPointerCount(); i++) s += e.getY(i);
        return s / e.getPointerCount();
    }
}
