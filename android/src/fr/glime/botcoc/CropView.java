package fr.glime.botcoc;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** Shows a picture and lets the finger draw a box on it (to cut a button out of a screenshot). */
final class CropView extends View {
    private Bitmap bmp;
    private final Paint pImage = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint pVoile = new Paint();
    private final Paint pTrait = new Paint();
    private final RectF dst = new RectF();
    private float sx, sy, ex, ey;
    private boolean selection;

    CropView(Context c) {
        super(c);
        pVoile.setColor(0x99000000);
        pTrait.setColor(0xFFC79BE0);
        pTrait.setStyle(Paint.Style.STROKE);
        pTrait.setStrokeWidth(4f);
    }

    void setBitmap(Bitmap b) {
        bmp = b;
        selection = false;
        invalidate();
    }

    private void calculer() {
        if (bmp == null || getWidth() == 0 || getHeight() == 0) {
            dst.set(0, 0, 0, 0);
            return;
        }
        float w = getWidth(), h = getHeight();
        float s = Math.min(w / bmp.getWidth(), h / bmp.getHeight());
        float dw = bmp.getWidth() * s, dh = bmp.getHeight() * s;
        dst.set((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2);
    }

    private RectF boite() {
        return new RectF(Math.min(sx, ex), Math.min(sy, ey), Math.max(sx, ex), Math.max(sy, ey));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (bmp == null) return;
        calculer();
        canvas.drawBitmap(bmp, null, dst, pImage);
        if (selection) {
            RectF r = boite();
            canvas.save();
            canvas.clipOutRect(r);
            canvas.drawRect(dst, pVoile);
            canvas.restore();
            canvas.drawRect(r, pTrait);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bmp == null) return false;
        calculer();
        float x = Math.max(dst.left, Math.min(dst.right, e.getX()));
        float y = Math.max(dst.top, Math.min(dst.bottom, e.getY()));
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                sx = ex = x;
                sy = ey = y;
                selection = true;
                break;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                ex = x;
                ey = y;
                break;
            default:
                return true;
        }
        invalidate();
        return true;
    }

    /** The box in picture pixels, or null if none was drawn (or it is too small to be a button). */
    Rect selection() {
        if (!selection || bmp == null) return null;
        calculer();
        if (dst.width() <= 0) return null;
        float k = bmp.getWidth() / dst.width();
        RectF r = boite();
        int x0 = Math.max(0, Math.round((r.left - dst.left) * k)), y0 = Math.max(0, Math.round((r.top - dst.top) * k));
        int x1 = Math.min(bmp.getWidth(), Math.round((r.right - dst.left) * k)), y1 = Math.min(bmp.getHeight(), Math.round((r.bottom - dst.top) * k));
        if (x1 - x0 < 8 || y1 - y0 < 8) return null;
        return new Rect(x0, y0, x1, y1);
    }
}
