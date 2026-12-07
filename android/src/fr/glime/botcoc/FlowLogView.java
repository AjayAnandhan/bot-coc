package fr.glime.botcoc;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** The log card of the Automations pages: the last 100 lines of the flow engine, scrollable, updated live. */
final class FlowLogView {
    final LinearLayout view;
    private final Activity act;
    private final TextView text;
    private final ScrollView scroll;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::update;
    private final Runnable listener = () -> handler.postDelayed(refresh, 120);

    FlowLogView(Activity a) {
        act = a;
        view = Ui.carte(a);
        LinearLayout head = Ui.ligne(a);
        TextView title = Ui.texte(a, 14, Ui.BLANC, true);
        title.setText("Log (last " + FlowLog.MAX + " lines)");
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(Ui.petitBouton(a, "Clear", Ui.VIOLET_CLAIR, () -> {
            FlowLog.clear();
            update();
        }));
        view.addView(head);
        scroll = new ScrollView(a);
        scroll.setBackground(Ui.fond(a, Ui.NOIR, 8, Ui.BORD, true));
        scroll.setOnTouchListener((v, e) -> {                      // scrolls inside the page's own scroll
            if (e.getAction() == MotionEvent.ACTION_DOWN || e.getAction() == MotionEvent.ACTION_MOVE) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            }
            return false;
        });
        text = Ui.texte(a, 12, Ui.TEXTE, false);
        text.setTypeface(android.graphics.Typeface.MONOSPACE);
        text.setPadding(Ui.px(a, 8), Ui.px(a, 6), Ui.px(a, 8), Ui.px(a, 6));
        text.setTextIsSelectable(true);
        scroll.addView(text);
        view.addView(scroll, Ui.lp(a, -1, Ui.px(a, 240), 8));
        update();
    }

    void start() {
        FlowLog.listen(listener);
        update();
    }

    void stop() {
        FlowLog.forget(listener);
        handler.removeCallbacks(refresh);
    }

    private void update() {
        List<String> lines = FlowLog.lines();
        boolean bottom = scroll.getScrollY() + scroll.getHeight() >= text.getBottom() - Ui.px(act, 40);
        if (lines.isEmpty()) {
            text.setText("Nothing yet. Start a flow, or let the bot run: each step of a flow is written here.");
            text.setTextColor(Ui.DOUX);
        } else {
            text.setText(String.join("\n", lines));
            text.setTextColor(Ui.TEXTE);
        }
        if (bottom) scroll.post(() -> scroll.fullScroll(android.view.View.FOCUS_DOWN));
    }
}
