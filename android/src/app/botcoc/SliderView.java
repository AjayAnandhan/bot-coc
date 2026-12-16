package app.botcoc;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Curseur de l'appli du PC : piste fine violette, poignée en étoile qui pivote de 45° tant
 *  qu'on la tient. */
final class SliderView extends View {
    interface Listener { void moved(double v); }

    private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG), full = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path star = new Path();
    private final float dp;
    private double min = 0, max = 1, step = 1, value = 0;
    private float angle = 0;
    private ValueAnimator animation;
    private Listener listener;

    SliderView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        star.moveTo(12, 0);
        star.cubicTo(12.75f, 6.6f, 17.4f, 11.25f, 24, 12);
        star.cubicTo(17.4f, 12.75f, 12.75f, 17.4f, 12, 24);
        star.cubicTo(11.25f, 17.4f, 6.6f, 12.75f, 0, 12);
        star.cubicTo(6.6f, 11.25f, 11.25f, 6.6f, 12, 0);
        star.close();
        background.setColor(0xFF1C0029);
        updateColors();
    }

    void bounds(double min, double max, double step) {
        this.min = min;
        this.max = max;
        this.step = step;
        invalidate();
    }

    void value(double v) {
        value = v;
        invalidate();
    }

    void listenTo(Listener e) { listener = e; }

    private float dimension() { return 20 * dp; }

    private void updateColors() {
        full.setColor(isEnabled() ? Overlay.PURPLE : 0xFF2B1838);
        handle.setColor(isEnabled() ? Overlay.STAR_COLOR : 0xFF4A3A55);
    }

    @Override
    public void setEnabled(boolean e) {
        super.setEnabled(e);
        updateColors();
        invalidate();
    }

    @Override
    protected void onMeasure(int lw, int lh) {
        setMeasuredDimension(MeasureSpec.getSize(lw), Math.round(28 * dp));
    }

    private double position() {
        double v = Math.max(min, Math.min(max, value));
        return max > min ? (v - min) / (max - min) : 0;
    }

    @Override
    protected void onDraw(Canvas c) {
        float e = dimension(), r = e / 2, cy = getHeight() / 2f, wide = getWidth() - e;
        c.drawRoundRect(new RectF(r, cy - 2 * dp, r + wide, cy + 2 * dp), 2 * dp, 2 * dp, background);
        float x = (float) (position() * wide);
        c.drawRoundRect(new RectF(r, cy - 2 * dp, r + x, cy + 2 * dp), 2 * dp, 2 * dp, full);
        c.save();
        c.translate(x + r, cy);
        c.rotate(angle);
        c.translate(-r, -r);
        c.scale(e / 24, e / 24);
        c.drawPath(star, handle);
        c.restore();
    }

    private void turnAround(float toward) {
        if (animation != null) animation.cancel();
        animation = ValueAnimator.ofFloat(angle, toward).setDuration(150);
        animation.setInterpolator(new DecelerateInterpolator(1.5f));
        animation.addUpdateListener(a -> {
            angle = (float) a.getAnimatedValue();
            invalidate();
        });
        animation.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!isEnabled()) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                turnAround(45);
                track(ev.getX());
                return true;
            case MotionEvent.ACTION_MOVE:
                track(ev.getX());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                turnAround(0);
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return false;
        }
    }

    private void track(float x) {
        float e = dimension(), wide = getWidth() - e;
        double p = Math.max(0, Math.min(1, (x - e / 2) / wide));
        double v = min + p * (max - min);
        v = Math.round((v - min) / step) * step + min;
        v = Math.max(min, Math.min(max, v));
        if (v != value) {
            value = v;
            invalidate();
            if (listener != null) listener.moved(v);
        }
    }
}
