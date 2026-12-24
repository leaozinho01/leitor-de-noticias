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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Atualização automática a cada 30 minutos, com aviso quando chegam notícias novas. */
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
        Map<String, JSONObject> byLink = new LinkedHashMap<>();
        for (int i = 0; i < articlesArr.length(); i++) {
            JSONObject o = articlesArr.getJSONObject(i);
            byLink.put(o.optString("link"), o);
        }

        List<JSONObject> fresh = new ArrayList<>();
        boolean anySuccess = false;
        for (int i = 0; i < sitesArr.length(); i++) {
            JSONObject o = sitesArr.getJSONObject(i);
            Engine.Site site = new Engine.Site(o.optString("name"), o.optString("page"),
                o.optString("feed"), o.optBoolean("scrape"));
            site.wordpress = o.optBoolean("wp");
            try {
                List<Engine.Article> articles = Engine.refresh(site);
                anySuccess = true;
                o.put("wp", site.wordpress);
                o.put("updated", System.currentTimeMillis());
                for (Engine.Article a : articles) {
                    JSONObject old = byLink.get(a.link);
                    if (old == null) {
                        JSONObject created = new JSONObject()
                            .put("site", a.site).put("title", a.title).put("link", a.link)
                            .put("summary", a.summary).put("date", a.date)
                            .put("favorite", false).put("read", false).put("saved", false)
                            .put("image", a.image).put("body", "")
                            .put("started", false).put("progress", 0).put("opened", 0);
                        byLink.put(a.link, created);
                        fresh.add(created);
                    } else if (!old.optBoolean("read") && !old.optBoolean("started")) {
                        // Segundo plano só mexe em não lida e não começada:
                        // nunca altera a notícia que ele está lendo/continuando.
                        old.put("title", a.title);
                        if (!a.summary.isEmpty()) old.put("summary", a.summary);
                        if (!a.date.isEmpty()) old.put("date", a.date);
                        if (old.optString("image").isEmpty() && !a.image.isEmpty())
                            old.put("image", a.image);
                    }
                }
            } catch (Exception ignored) {}
        }
        if (!anySuccess) return;
        List<JSONObject> all = new ArrayList<>(byLink.values());
        // Não lidas em cima, já lidas no fim; dentro de cada grupo, mais novas primeiro.
        all.sort((a, b) -> {
            boolean ra = a.optBoolean("read"), rb = b.optBoolean("read");
            if (ra != rb) return ra ? 1 : -1;
            long da = Engine.dateMillis(a.optString("date"));
            long db = Engine.dateMillis(b.optString("date"));
            return da == db ? 0 : (da > db ? -1 : 1);
        });
        if (all.size() > 8000) {
            List<JSONObject> keep = new ArrayList<>();
            for (JSONObject o : all) if (o.optBoolean("favorite") || o.optBoolean("saved") || (o.optBoolean("started") && !o.optBoolean("read"))) keep.add(o);
            for (JSONObject o : all) {
                if (keep.size() >= 8000) break;
                if (!o.optBoolean("favorite") && !o.optBoolean("saved") && !(o.optBoolean("started") && !o.optBoolean("read"))) keep.add(o);
            }
            all = keep;
        }
        JSONArray merged = new JSONArray();
        for (JSONObject o : all) merged.put(o);
        prefs.edit().putString("articles", merged.toString())
            .putString("sites", sitesArr.toString())
            .putLong("last_refresh", System.currentTimeMillis()).apply();
        if (fresh.isEmpty()) return;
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
