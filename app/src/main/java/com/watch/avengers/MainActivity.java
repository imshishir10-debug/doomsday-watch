package com.watch.avengers;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {
    static final String DEFAULT_URL = "https://starcineplex.com/movies/avengers-doomsday";
    static final int NEON = Color.rgb(57, 255, 20);
    static final int DIM = Color.rgb(20, 120, 30);
    static final int PANEL = Color.rgb(6, 30, 8);

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView statusView;
    private LinearLayout alarmPanel;
    private TextView alarmText;
    private EditText urlEdit, intervalEdit;
    private CheckBox changeBox;
    private boolean flash;

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable box(int fill, int stroke, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setStroke(dp(2), stroke);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(true);
        b.setTextColor(NEON);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(box(PANEL, NEON, 10));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        return b;
    }

    private void styleEdit(EditText e) {
        e.setTextColor(NEON);
        e.setHintTextColor(DIM);
        e.setBackground(box(Color.BLACK, DIM, 8));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        e.setLayoutParams(lp);
    }

    private Intent svc(String action) {
        return new Intent(this, WatchService.class).setAction(action);
    }

    private View.OnClickListener svcClick(final String action, final boolean saveFirst) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (saveFirst) save();
                startForegroundService(svc(action));
            }
        };
    }

    private void save() {
        int interval = 60;
        try {
            interval = Integer.parseInt(intervalEdit.getText().toString().trim());
        } catch (Exception ignored) {
        }
        getSharedPreferences("cfg", MODE_PRIVATE).edit()
                .putString("url", urlEdit.getText().toString().trim())
                .putInt("interval", interval)
                .putBoolean("change", changeBox.isChecked()).apply();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        SharedPreferences p = getSharedPreferences("cfg", MODE_PRIVATE);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.BLACK);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(32), dp(16), dp(24));
        sv.addView(root);

        // logo + title
        ImageView logo = new ImageView(this);
        int logoRes = getResources().getIdentifier("ic_launcher", "mipmap", getPackageName());
        if (logoRes != 0) logo.setImageResource(logoRes);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(120), dp(120));
        llp.gravity = Gravity.CENTER_HORIZONTAL;
        logo.setLayoutParams(llp);
        root.addView(logo);

        TextView title = new TextView(this);
        title.setText("AVENGERS: DOOMSDAY");
        title.setTextColor(NEON);
        title.setTextSize(26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setLetterSpacing(0.12f);
        title.setPadding(0, dp(12), 0, 0);
        root.addView(title);
        TextView sub = new TextView(this);
        sub.setText("TICKET WATCH");
        sub.setTextColor(DIM);
        sub.setTextSize(14);
        sub.setGravity(Gravity.CENTER);
        sub.setLetterSpacing(0.4f);
        root.addView(sub);

        // alarm panel (hidden until ringing)
        alarmPanel = new LinearLayout(this);
        alarmPanel.setOrientation(LinearLayout.VERTICAL);
        alarmPanel.setGravity(Gravity.CENTER);
        alarmPanel.setPadding(dp(16), dp(32), dp(16), dp(32));
        alarmPanel.setVisibility(View.GONE);
        alarmText = new TextView(this);
        alarmText.setText("TICKETS LIVE?");
        alarmText.setTextSize(38);
        alarmText.setTypeface(Typeface.DEFAULT_BOLD);
        alarmText.setGravity(Gravity.CENTER);
        alarmPanel.addView(alarmText);
        alarmPanel.addView(button("OPEN TICKET PAGE", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(urlEdit.getText().toString().trim())));
            }
        }));
        alarmPanel.addView(button("STOP ALARM", svcClick(WatchService.ACT_STOP_ALARM, false)));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(16);
        root.addView(alarmPanel, alp);

        urlEdit = new EditText(this);
        urlEdit.setText(p.getString("url", DEFAULT_URL));
        styleEdit(urlEdit);
        root.addView(urlEdit);

        intervalEdit = new EditText(this);
        intervalEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        intervalEdit.setHint("Seconds between checks");
        intervalEdit.setText(String.valueOf(p.getInt("interval", 60)));
        styleEdit(intervalEdit);
        root.addView(intervalEdit);

        changeBox = new CheckBox(this);
        changeBox.setText("Alarm on ANY page change (may cause false alarms)");
        changeBox.setTextColor(NEON);
        changeBox.setButtonTintList(ColorStateList.valueOf(NEON));
        changeBox.setChecked(p.getBoolean("change", true));
        root.addView(changeBox);

        root.addView(button("START WATCHING", svcClick(WatchService.ACT_START, true)));
        root.addView(button("STOP WATCHING", svcClick(WatchService.ACT_STOP, false)));
        root.addView(button("TEST ALARM", svcClick(WatchService.ACT_TEST, false)));
        root.addView(button("ALLOW UNRESTRICTED BATTERY (do this once)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                }
            }
        }));

        statusView = new TextView(this);
        statusView.setTextSize(16);
        statusView.setTextColor(NEON);
        statusView.setTypeface(Typeface.MONOSPACE);
        statusView.setBackground(box(Color.BLACK, DIM, 8));
        statusView.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(16);
        root.addView(statusView, slp);

        setContentView(sv);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        ui.post(refresh);
    }

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            statusView.setText((WatchService.running ? "> RUNNING\n" : "> NOT RUNNING\n") + WatchService.status);
            if (WatchService.ringing) {
                alarmPanel.setVisibility(View.VISIBLE);
                flash = !flash;
                alarmPanel.setBackgroundColor(flash ? NEON : Color.BLACK);
                alarmText.setTextColor(flash ? Color.BLACK : NEON);
            } else {
                alarmPanel.setVisibility(View.GONE);
            }
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(refresh);
        super.onDestroy();
    }
}
