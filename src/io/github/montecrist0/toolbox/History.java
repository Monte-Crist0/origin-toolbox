package io.github.montecrist0.toolbox;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** A short, newest-first log of what the toolbox did, shown on the main screen. */
final class History {
    private History() {}

    static synchronized String add(Context c, String line) {
        Log.i("Toolbox", line);
        String stamp = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(new Date());
        SharedPreferences p = c.getSharedPreferences("log", Context.MODE_PRIVATE);
        String all = stamp + "  " + line + "\n" + p.getString("lines", "");
        if (all.length() > 6000) all = all.substring(0, 6000);
        p.edit().putString("lines", all).apply();
        return line;
    }

    static String get(Context c) {
        return c.getSharedPreferences("log", Context.MODE_PRIVATE).getString("lines", "");
    }
}
