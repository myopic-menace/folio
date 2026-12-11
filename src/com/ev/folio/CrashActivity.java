package com.ev.folio;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;

/** Deliberately bare: no shared UI code, so it still works when the rest of the app is what broke. */
public class CrashActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        final String trace = getIntent().getStringExtra("trace") == null ? "(no details)" : getIntent().getStringExtra("trace");
        float d = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * d);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(0xFF0F1626);
        col.setFitsSystemWindows(true);
        col.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("Folio crashed");
        title.setTextSize(22);
        title.setTextColor(0xFFEAF2FA);
        col.addView(title);
        TextView sub = new TextView(this);
        sub.setText("Tap Copy and paste this into the chat so it can be fixed.");
        sub.setTextSize(14);
        sub.setTextColor(0xFF8C99AD);
        sub.setPadding(0, (int) (6 * d), 0, (int) (14 * d));
        col.addView(sub);
        LinearLayout buttons = new LinearLayout(this);
        Button copy = new Button(this);
        copy.setText("Copy");
        copy.setOnClickListener(new android.view.View.OnClickListener() { public void onClick(android.view.View v) {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("Folio crash", trace));
            Toast.makeText(CrashActivity.this, "Copied", Toast.LENGTH_SHORT).show();
        } });
        buttons.addView(copy);
        Button share = new Button(this);
        share.setText("Share");
        share.setOnClickListener(new android.view.View.OnClickListener() { public void onClick(android.view.View v) {
            Intent s = new Intent(Intent.ACTION_SEND);
            s.setType("text/plain");
            s.putExtra(Intent.EXTRA_TEXT, trace);
            startActivity(Intent.createChooser(s, "Share crash report"));
        } });
        buttons.addView(share);
        col.addView(buttons);
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(trace);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(0xFFD5DEE8);
        tv.setTextIsSelectable(true);
        tv.setPadding(0, (int) (14 * d), 0, 0);
        sv.addView(tv);
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(col);
    }
}
