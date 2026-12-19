package br.com.leaozinho01.leitornoticias;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Atualização automática a cada 6 horas, com aviso quando chegam notícias novas. */
public class UpdateReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            MainActivity.scheduleAutoUpdate(context);
            return;
        }
        PendingResult pending = goAsync();
        new Thread(() -> {
            try { update(context); } catch (Exception ignored) {}
            pending.finish();
        }).start();
    }

    private void update(Context context) throws Exception {
        SharedPreferences prefs = context.getSharedPreferences("leitor_noticias", Context.MODE_PRIVATE);
        JSONArray sitesArr = new JSONArray(prefs.getString("sites", "[]"));
        JSONArray articlesArr = new JSONArray(prefs.getString("articles", "[]"));
        if (sitesArr.length() == 0) return;
        Set<String> known = new HashSet<>();
        for (int i = 0; i < articlesArr.length(); i++) known.add(articlesArr.getJSONObject(i).optString("link"));

        List<JSONObject> fresh = new ArrayList<>();
        for (int i = 0; i < sitesArr.length(); i++) {
            JSONObject o = sitesArr.getJSONObject(i);
            Engine.Site site = new Engine.Site(o.optString("name"), o.optString("page"),
                o.optString("feed"), o.optBoolean("scrape"));
            try {
                for (Engine.Article a : Engine.refresh(site)) {
                    if (known.contains(a.link)) continue;
                    known.add(a.link);
                    fresh.add(new JSONObject()
                        .put("site", a.site).put("title", a.title).put("link", a.link)
                        .put("summary", a.summary).put("date", a.date)
                        .put("favorite", false).put("read", false).put("saved", false)
                        .put("image", a.image).put("body", ""));
                }
            } catch (Exception ignored) {}
        }
        if (fresh.isEmpty()) return;
        // Novas primeiro, guardadas depois (teto de 600).
        JSONArray merged = new JSONArray();
        for (JSONObject o : fresh) merged.put(o);
        for (int i = 0; i < articlesArr.length() && merged.length() < 600; i++) merged.put(articlesArr.get(i));
        prefs.edit().putString("articles", merged.toString())
            .putLong("last_refresh", System.currentTimeMillis()).apply();
        notify(context, fresh.size(), fresh.get(0).optString("title"));
    }

    private void notify(Context context, int count, String firstTitle) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("noticias") == null) {
            nm.createNotificationChannel(new NotificationChannel(
                "noticias", "Notícias novas", NotificationManager.IMPORTANCE_DEFAULT));
        }
        Intent open = new Intent(context, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(context, 5, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(context, "noticias")
            : new Notification.Builder(context);
        Notification notification = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(count == 1 ? "1 notícia nova chegou!" : count + " notícias novas chegaram!")
            .setContentText(firstTitle)
            .setStyle(new Notification.BigTextStyle().bigText(firstTitle))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build();
        try { nm.notify(1001, notification); } catch (SecurityException ignored) {}
    }
}
