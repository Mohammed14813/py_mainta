package com.mikrolink.app;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.view.View;

/** Displays the supplied MicroLink dashboard layout. This build is UI-only; no controls are wired. */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.rgb(12, 35, 73));
        getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        setContentView(R.layout.activity_main);
    }
}
