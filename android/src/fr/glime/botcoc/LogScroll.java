package fr.glime.botcoc;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.ScrollView;

/** A ScrollView for the log that keeps your finger when it can scroll. The small log box sits
 *  inside the main screen, which also scrolls: without this, dragging inside the box moves the
 *  whole page instead of the log. */
final class LogScroll extends ScrollView {
    LogScroll(Context c) { super(c); }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && getParent() != null
                && (canScrollVertically(1) || canScrollVertically(-1))) {
            getParent().requestDisallowInterceptTouchEvent(true);     // the page must not take this gesture
        }
        return super.dispatchTouchEvent(e);
    }
}
