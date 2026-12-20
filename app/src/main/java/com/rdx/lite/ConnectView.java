package com.rdx.lite;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * The connect control, drawn in one view (no drawables re-created per state):
 * a disc with a thin track ring. Idle: quiet surface. Connecting: one short
 * accent arc travels round the ring (the only motion, and only while work is
 * really happening). Connected: the disc fills with the accent.
 * Presses scale it down a little at once, so a tap is felt before any work.
 */
final class ConnectView extends View {
    private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sub = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final float dp;
    private int state = -1;
    private String main = "", hint = "";
    private float angle;
    private ValueAnimator spin;

    ConnectView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        float sp = c.getResources().getDisplayMetrics().scaledDensity;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(1.5f * dp);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeWidth(3f * dp);
        arc.setStrokeCap(Paint.Cap.ROUND);
        arc.setColor(Ui.ACCENT);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTextSize(19 * sp);
        label.setTypeface(Ui.MEDIUM);
        sub.setTextAlign(Paint.Align.CENTER);
        sub.setTextSize(12 * sp);
        setClickable(true);
        setFocusable(true);
        setState(Svc.IDLE);
    }

    void setState(int s) {
        if (s == state) return;
        state = s;
        if (s == Svc.CONNECTED) {
            disc.setColor(Ui.ACCENT);
            ring.setColor(Ui.ACCENT_DIM);
            label.setColor(Ui.ON_ACCENT);
            sub.setColor(Ui.ON_ACCENT_2);
            main = "وصل";
            hint = "لمس برای قطع";
        } else if (s == Svc.CONNECTING) {
            disc.setColor(Ui.SURFACE);
            ring.setColor(Ui.LINE_STRONG);
            label.setColor(Ui.TEXT);
            sub.setColor(Ui.TEXT2);
            main = "در حال اتصال";
            hint = "لمس برای لغو";
        } else {
            disc.setColor(Ui.SURFACE);
            ring.setColor(Ui.ACCENT);
            label.setColor(Ui.TEXT);
            sub.setColor(Ui.TEXT2);
            main = "اتصال";
            hint = "";
        }
        setContentDescription(main);
        if (s == Svc.CONNECTING) startSpin(); else stopSpin();
        invalidate();
    }

    private void startSpin() {
        if (spin != null) return;
        spin = ValueAnimator.ofFloat(0f, 360f);
        spin.setDuration(1100);
        spin.setRepeatCount(ValueAnimator.INFINITE);
        spin.setInterpolator(new LinearInterpolator());
        spin.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator a) {
                angle = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        spin.start();
    }

    private void stopSpin() {
        if (spin != null) { spin.cancel(); spin = null; }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopSpin();
        super.onDetachedFromWindow();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) animate().scaleX(0.96f).scaleY(0.96f).setDuration(70).start();
        else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) animate().scaleX(1f).scaleY(1f).setDuration(120).start();
        return super.onTouchEvent(e);
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float r = Math.min(cx, cy) - 4 * dp;
        c.drawCircle(cx, cy, r, ring);
        c.drawCircle(cx, cy, r - 8 * dp, disc);
        if (state == Svc.CONNECTING) {
            oval.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(oval, angle - 90, 70, false, arc);
        }
        float lh = label.descent() - label.ascent();
        if (hint.isEmpty()) {
            c.drawText(main, cx, cy - (label.ascent() + label.descent()) / 2, label);
        } else {
            float sh = sub.descent() - sub.ascent();
            float top = cy - (lh + 4 * dp + sh) / 2;
            c.drawText(main, cx, top - label.ascent(), label);
            c.drawText(hint, cx, top + lh + 4 * dp - sub.ascent(), sub);
        }
    }
}
