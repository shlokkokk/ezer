package com.shlok.ezer.cap.phone.a11y;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public class PlainTestActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView text = new TextView(this);
        text.setText("plain page");
        text.setTextSize(32f);
        setContentView(text);
    }
}
