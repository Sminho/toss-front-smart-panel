package com.minho.tossfacewake;

import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.WebView;

import androidx.appcompat.app.AppCompatActivity;

public final class PrivacyPolicyActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("개인정보 처리 안내");
        WebView page = new WebView(this);
        page.setBackgroundColor(Color.rgb(11, 18, 30));
        page.getSettings().setJavaScriptEnabled(false);
        page.loadUrl("file:///android_asset/privacy-policy-ko.html");
        setContentView(page);

        if (Build.VERSION.SDK_INT >= 35) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) controller.show(WindowInsets.Type.systemBars());
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
            page.requestApplyInsets();
        }
    }
}
