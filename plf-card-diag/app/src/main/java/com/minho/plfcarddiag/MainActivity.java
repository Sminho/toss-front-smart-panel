package com.minho.plfcarddiag;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;

/**
 * Standalone card-reader diagnostic viewer. It only displays the
 * non-sensitive read diagnostics written by the root helper daemon
 * (IC presence status, MS return code and per-track field lengths).
 * Card numbers / track contents are never written or shown.
 */
public class MainActivity extends Activity {
    private TextView logView;
    private String lastText = "";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            refresh();
            ui.postDelayed(this, 500);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        logView = new TextView(this);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        logView.setPadding(pad, pad, pad, pad);
        logView.setTextSize(14);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        logView.setGravity(Gravity.TOP | Gravity.START);
        logView.setText("카드 리더 진단 로그를 기다리는 중...\n\n"
                + "IC 카드를 넣거나 MS 카드를 긁어 보세요.\n"
                + "(카드 번호·트랙 원문 데이터는 표시하지 않습니다)");
        scroll.addView(logView, new ScrollView.LayoutParams(-1, -2));
        setContentView(scroll);
        ui.post(poll);
    }

    @Override protected void onDestroy() {
        ui.removeCallbacks(poll);
        super.onDestroy();
    }

    private void refresh() {
        try {
            File file = new File(getFilesDir(), "diag_log.txt");
            if (!file.exists()) return;
            FileInputStream input = new FileInputStream(file);
            byte[] buffer = new byte[(int) Math.min(file.length(), 262144)];
            int read = input.read(buffer);
            input.close();
            if (read <= 0) return;
            String text = new String(buffer, 0, read, StandardCharsets.UTF_8);
            if (!text.equals(lastText)) {
                lastText = text;
                logView.setText(text);
            }
        } catch (Exception ignored) { }
    }
}
