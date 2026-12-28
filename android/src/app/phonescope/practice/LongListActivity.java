package app.phonescope.practice;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;

/**
 * A catalogue of 500 rows, each slow to draw: scroll it and run Wiresay's smoothness check. The work is done where a row
 * is made, on the main thread, which is how a list stutters in a real app: a picture decoded there, a layout too deep.
 */
public final class LongListActivity extends Activity {
    private static final int ROWS = 500;
    private static final int ROW_TAKES_MS = 25;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ListView list = new ListView(this);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        list.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return ROWS; }
            @Override public Object getItem(int i) { return i; }
            @Override public long getItemId(int i) { return i; }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                SystemClock.sleep(ROW_TAKES_MS);  // the bug left in on purpose
                TextView row = new TextView(LongListActivity.this);
                row.setText("Catalogue row " + (i + 1) + "\nA row that is slow to draw");
                row.setTextSize(15);
                row.setPadding(pad, pad / 2, pad, pad / 2);
                return row;
            }
        });
        FrameLayout frame = new FrameLayout(this);
        frame.setFitsSystemWindows(true);
        frame.addView(list);
        setContentView(frame);
    }
}
