package br.com.leaozinho01.leitornoticias;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Leitor de Notícias — refeito do zero seguindo o espaço aprovado.
 * Regra de ouro das cores: uma única paleta é escolhida (claro ou escuro) e TODAS as
 * telas pintam fundo, cartões e textos explicitamente com ela. Nada herda cor do tema.
 */
public class MainActivity extends Activity {

    // ---------- Paleta (hex exatos do espaço) ----------
    static final class Palette {
        final boolean dark;
        final int bg, surface, surfaceAlt, text, secondary, border, accent, onAccent, ink, onInk;
        Palette(boolean dark) {
            this.dark = dark;
            if (dark) {
                bg = 0xFF101623; surface = 0xFF182238; surfaceAlt = 0xFF1F2C47;
                text = 0xFFEEF1F7; secondary = 0xFFA3AEC2; border = 0xFF2A3854;
                accent = 0xFFE8604F; onAccent = 0xFFFFFFFF;
                ink = 0xFFEEF1F7; onInk = 0xFF101623;
            } else {
                bg = 0xFFFDFCFA; surface = 0xFFFFFFFF; surfaceAlt = 0xFFF3F1EC;
                text = 0xFF16233F; secondary = 0xFF5B6579; border = 0xFFE3E0D8;
                accent = 0xFFC8352B; onAccent = 0xFFFFFFFF;
                ink = 0xFF16233F; onInk = 0xFFFDFCFA;
            }
        }
    }

    private Palette pal;
    private SharedPreferences prefs;
    private final ExecutorService io = Executors.newFixedThreadPool(4);
    private final ExecutorService imageIo = Executors.newFixedThreadPool(3);
    private final Map<String, Bitmap> imageCache = new LinkedHashMap<>();
    private final Set<String> imageLookups = new HashSet<>();
    private final List<Runnable> pendingImageLookups = new ArrayList<>();
    private final Map<String, List<Object[]>> imageWaiters = new HashMap<>();
    private int activeImageLookups = 0;

    private List<Engine.Site> sites = new ArrayList<>();
    private List<Engine.Article> articles = new ArrayList<>();

    private int tab = 0;               // 0 Notícias, 1 Meus sites, 2 Salvos, 3 Adicionar
    private String filter = "Todas";   // Todas, Não lidas ou nome do site
    private String query = "";
    private int savedTab = 0;          // 0 Favoritos, 1 Ler depois
    private Engine.Article reading;    // notícia aberta (null = lista)
    private boolean confirmFinish = false; // aguardando confirmação do "Terminei de ler"
    private String editingSite;        // nome do site em edição
    private String removingSite;
    private String addError = "";
    private int visibleLimit = 60;     // quantas notícias a lista mostra (botão Mostrar mais)
    private long lastAutoAttempt = 0;
    private final Handler periodic = new Handler(Looper.getMainLooper());
    private final Runnable periodicRefresh = new Runnable() {
        @Override public void run() {
            maybeAutoRefresh();
            periodic.postDelayed(this, 30 * 60_000L);
        }
    };
    private boolean busy = false;
    private TextToSpeech tts;
    private boolean speaking = false;

    private FrameLayout root;
    private LinearLayout contentHost;
    private LinearLayout bottomBar;
    private FrameLayout overlay;

    private static final String[][] SUGGESTIONS = {
        {"CNN Brasil", "cnnbrasil.com.br", "Notícias do Brasil e do mundo", "Notícias"},
        {"BBC News Brasil", "bbc.com/portuguese", "Jornalismo internacional em português", "Notícias"},
        {"DW Brasil", "dw.com/pt-br", "Notícias da Alemanha e do mundo", "Notícias"},
        {"Canaltech", "canaltech.com.br", "Tecnologia, celulares e ciência", "Tecnologia"},
        {"Tecnoblog", "tecnoblog.net", "Tecnologia explicada de forma simples", "Tecnologia"},
        {"Adrenaline", "adrenaline.com.br", "Games, hardware e tecnologia", "Jogos"},
        {"IGN Brasil", "br.ign.com", "Games, filmes e séries", "Jogos"},
        {"TudoCelular", "tudocelular.com", "Celulares e tecnologia móvel", "Tecnologia"},
        {"Mundo Conectado", "mundoconectado.com.br", "Games e tecnologia", "Jogos"},
        {"Mais Fé", "maisfe.org", "Fé, família e inspiração", "Fé"},
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("leitor_noticias", MODE_PRIVATE);
        loadData();
        pal = new Palette(isDark());
        if (Build.VERSION.SDK_INT >= 29) getWindow().getDecorView().setForceDarkAllowed(false);

        root = new FrameLayout(this);
        root.setBackgroundColor(pal.bg);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setBackgroundColor(pal.bg);
        contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);
        contentHost.setBackgroundColor(pal.bg);
        column.addView(contentHost, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        column.addView(bottomBar, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(column, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay = new FrameLayout(this);
        overlay.setVisibility(View.GONE);
        root.addView(overlay, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        ensureChannel();
        scheduleAutoUpdate(this);
        render();
        maybeAutoRefresh();
        periodic.postDelayed(periodicRefresh, 30 * 60_000L);
    }

    @Override protected void onResume() {
        super.onResume();
        // Voltou para o aplicativo: busca notícias novas sem esperar.
        maybeAutoRefresh();
    }

    @Override protected void onDestroy() {
        periodic.removeCallbacks(periodicRefresh);
        if (tts != null) { tts.stop(); tts.shutdown(); }
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (overlay.getVisibility() == View.VISIBLE) return;
        if (reading != null) { continueLater(); return; }
        super.onBackPressed();
    }

    private boolean isDark() {
        int mode = prefs.getInt("dark_mode", -1); // -1 segue o telefone, 0 claro, 1 escuro
        if (mode == 0) return false;
        if (mode == 1) return true;
        int night = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }

    private void toggleDark() {
        prefs.edit().putInt("dark_mode", pal.dark ? 0 : 1).apply();
        pal = new Palette(isDark());
        root.setBackgroundColor(pal.bg);
        render();
    }

    // ---------- Dados (mesmo formato das versões anteriores: instala por cima sem perder nada) ----------
    private void loadData() {
        sites = new ArrayList<>(); articles = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("sites", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Engine.Site s = new Engine.Site(o.optString("name"), o.optString("page"),
                    o.optString("feed"), o.optBoolean("scrape"));
                s.category = o.optString("category");
                s.wordpress = o.optBoolean("wp");
                s.updatedAt = o.optLong("updated");
                sites.add(s);
            }
        } catch (Exception ignored) {}
        try {
            JSONArray arr = new JSONArray(prefs.getString("articles", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Engine.Article a = new Engine.Article(o.optString("site"), Engine.decode(o.optString("title")),
                    o.optString("link"), Engine.decode(o.optString("summary")), o.optString("date"));
                a.favorite = o.optBoolean("favorite");
                a.read = o.optBoolean("read");
                a.saved = o.optBoolean("saved");
                a.started = o.optBoolean("started");
                a.progress = o.optDouble("progress", 0);
                a.openedAt = o.optLong("opened");
                a.image = o.optString("image");
                a.body = o.optString("body");
                articles.add(a);
            }
        } catch (Exception ignored) {}
        Engine.sortArticles(articles);
    }

    private void saveData() {
        try {
            JSONArray sa = new JSONArray();
            for (Engine.Site s : sites) sa.put(new JSONObject()
                .put("name", s.name).put("page", s.pageUrl).put("feed", s.feedUrl)
                .put("scrape", s.scrape).put("wp", s.wordpress).put("category", s.category).put("updated", s.updatedAt));
            JSONArray aa = new JSONArray();
            for (Engine.Article a : articles) aa.put(new JSONObject()
                .put("site", a.site).put("title", a.title).put("link", a.link)
                .put("summary", a.summary).put("date", a.date).put("favorite", a.favorite)
                .put("read", a.read).put("saved", a.saved).put("image", a.image).put("body", a.body)
                    .put("started", a.started).put("progress", a.progress).put("opened", a.openedAt));
            prefs.edit().putString("sites", sa.toString()).putString("articles", aa.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** Junta notícias novas sem apagar as dos outros sites nem favoritas/salvas. */
    private int mergeArticles(List<Engine.Article> fresh) {
        Map<String, Engine.Article> byLink = new LinkedHashMap<>();
        for (Engine.Article a : articles) byLink.put(a.link, a);
        int added = 0;
        for (Engine.Article f : fresh) {
            Engine.Article old = byLink.get(f.link);
            if (old == null) { byLink.put(f.link, f); added++; }
            else if (!old.read && !old.started) {
                // Atualização em segundo plano só mexe em notícia não lida e
                // não começada: nunca altera a que ele está lendo/continuando.
                old.title = f.title;
                if (!f.summary.isEmpty()) old.summary = f.summary;
                if (!f.image.isEmpty() && old.image.isEmpty()) old.image = f.image;
                if (!f.date.isEmpty()) old.date = f.date;
            }
        }
        List<Engine.Article> all = new ArrayList<>(byLink.values());
        Engine.sortArticles(all);
        if (all.size() > 8000) {
            // Teto alto para caber todos os sites; saem primeiro as já lidas
            // mais antigas. Favoritas e salvas nunca são apagadas aqui.
            List<Engine.Article> keep = new ArrayList<>();
            for (Engine.Article a : all) if (a.favorite || a.saved || (a.started && !a.read)) keep.add(a);
            for (Engine.Article a : all) {
                if (keep.size() >= 8000) break;
                if (!a.favorite && !a.saved && !(a.started && !a.read)) keep.add(a);
            }
            all = keep;
            Engine.sortArticles(all);
        }
        articles = all;
        saveData();
        return added;
    }

    private boolean saveScheduled = false;
    /** Salva agrupando várias mudanças seguidas (ex.: fotos encontradas). */
    private void saveDataSoon() {
        if (saveScheduled) return;
        saveScheduled = true;
        periodic.postDelayed(() -> { saveScheduled = false; saveData(); }, 2000);
    }

    private int unreadCount() {
        int n = 0; for (Engine.Article a : articles) if (!a.read) n++; return n;
    }
    private int unreadOf(String site) {
        int n = 0; for (Engine.Article a : articles) if (!a.read && a.site.equals(site)) n++; return n;
    }
    private int countOf(String site) {
        int n = 0; for (Engine.Article a : articles) if (a.site.equals(site)) n++; return n;
    }

    // ---------- Helpers de desenho (tudo pintado explicitamente com a paleta) ----------
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView tv(String text, float size, int color, boolean bold, boolean serif) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(serif ? Typeface.SERIF : Typeface.SANS_SERIF, bold ? Typeface.BOLD : Typeface.NORMAL);
        t.setIncludeFontPadding(false);
        return t;
    }

    private GradientDrawable shape(int fill, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp((int) radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(1) / 2), stroke);
        return g;
    }

    private TextView pill(String text, int fill, int color, int stroke) {
        TextView b = tv(text, 14, color, true, false);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
        b.setBackground(shape(fill, stroke, 999));
        b.setClickable(true);
        return b;
    }

    private LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }
    private LinearLayout.LayoutParams lpWrap() { return lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); }
    private LinearLayout.LayoutParams lpMatch() { return lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); }

    private void space(LinearLayout parent, int heightDp) {
        View v = new View(this);
        parent.addView(v, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp)));
    }

    private ScrollView scrollWith(LinearLayout content) {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(pal.bg);
        sv.setFillViewport(false);
        content.setBackgroundColor(pal.bg);
        sv.addView(content, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private LinearLayout page() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(pal.bg);
        page.setPadding(dp(16), dp(20), dp(16), dp(32));
        return page;
    }

    /** Espaço da imagem da notícia, com reserva visual enquanto ela carrega ou é procurada. */
    private FrameLayout articleImage(Engine.Article a, int heightDp, int radiusDp) {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(shape(pal.surfaceAlt, pal.border, radiusDp));
        frame.setContentDescription("Imagem da notícia: " + a.title);
        TextView placeholder = tv("📰", heightDp >= 160 ? 44 : 30, pal.secondary, false, false);
        placeholder.setGravity(Gravity.CENTER);
        frame.addView(placeholder, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setContentDescription("Imagem da notícia: " + a.title);
        frame.addView(iv, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (a.image != null && !a.image.isEmpty()) {
            loadImage(iv, Engine.resolveImage(a.link, a.image), placeholder);
        } else {
            queueImageLookup(a, iv, placeholder);
        }
        return frame;
    }

    /** Se o feed não trouxe imagem, procura a imagem principal na página original. */
    private void queueImageLookup(Engine.Article a, ImageView iv, TextView placeholder) {
        synchronized (imageLookups) {
            List<Object[]> waiters = imageWaiters.get(a.link);
            if (waiters == null) { waiters = new ArrayList<>(); imageWaiters.put(a.link, waiters); }
            waiters.add(new Object[]{iv, placeholder});
            if (!imageLookups.add(a.link)) return;
            pendingImageLookups.add(() -> imageIo.execute(() -> {
                String image = "";
                try { image = Engine.articleImage(a.link); } catch (Exception ignored) {}
                String found = image;
                runOnUiThread(() -> {
                    List<Object[]> targets;
                    synchronized (imageLookups) {
                        activeImageLookups--;
                        targets = imageWaiters.remove(a.link);
                    }
                    if (!found.isEmpty()) {
                        a.image = found;
                        saveDataSoon();
                    }
                    if (targets != null) {
                        for (Object[] target : targets) {
                            ImageView targetImage = (ImageView) target[0];
                            TextView targetPlaceholder = (TextView) target[1];
                            if (!found.isEmpty()) loadImage(targetImage, found, targetPlaceholder);
                            else {
                                targetPlaceholder.setText("📰\nSem imagem");
                                targetPlaceholder.setTextSize(13);
                            }
                        }
                    }
                    startPendingImageLookups();
                });
            }));
        }
        startPendingImageLookups();
    }

    private void startPendingImageLookups() {
        List<Runnable> start = new ArrayList<>();
        synchronized (imageLookups) {
            while (activeImageLookups < 3 && !pendingImageLookups.isEmpty()) {
                start.add(pendingImageLookups.remove(0));
                activeImageLookups++;
            }
        }
        for (Runnable task : start) task.run();
    }

    private void loadImage(ImageView iv, String url, TextView placeholder) {
        if (url == null || url.isEmpty()) return;
        iv.setTag(url);
        Bitmap cached;
        synchronized (imageCache) { cached = imageCache.get(url); }
        if (cached != null) {
            iv.setImageBitmap(cached);
            if (placeholder != null) placeholder.setVisibility(View.GONE);
            return;
        }
        io.execute(() -> {
            Bitmap bmp = downloadBitmap(url);
            if (bmp == null) return;
            synchronized (imageCache) {
                imageCache.put(url, bmp);
                while (imageCache.size() > 60) {
                    java.util.Iterator<String> it = imageCache.keySet().iterator();
                    it.next(); it.remove();
                }
            }
            runOnUiThread(() -> {
                if (url.equals(iv.getTag())) {
                    iv.setImageBitmap(bmp);
                    if (placeholder != null) placeholder.setVisibility(View.GONE);
                }
            });
        });
    }

    private Bitmap downloadBitmap(String startUrl) {
        String url = startUrl;
        for (int redirect = 0; redirect < 5; redirect++) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) LeitorDeNoticias/3.2");
                c.setRequestProperty("Accept", "image/avif,image/webp,image/png,image/jpeg,image/*;q=0.8");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String location = c.getHeaderField("Location");
                    if (location == null || location.isEmpty()) return null;
                    url = new URL(new URL(url), location).toString();
                    continue;
                }
                if (code >= 400) return null;
                InputStream in = c.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) > 0 && bos.size() < 10_000_000) bos.write(buffer, 0, n);
                in.close();
                byte[] bytes = bos.toByteArray();
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = 1;
                while (Math.max(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 1280) {
                    options.inSampleSize *= 2;
                }
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            } catch (Exception e) {
                return null;
            } finally {
                if (c != null) c.disconnect();
            }
        }
        return null;
    }

    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }

    private void showLoading(String title) {
        overlay.removeAllViews();
        overlay.setBackgroundColor(pal.dark ? 0xE6101623 : 0xE6FDFCFA);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(32), dp(32), dp(32), dp(32));
        box.setBackground(shape(pal.surface, pal.border, 20));
        ProgressBar bar = new ProgressBar(this);
        box.addView(bar, lp(dp(48), dp(48)));
        space(box, 16);
        TextView t = tv(title, 18, pal.text, true, true);
        t.setGravity(Gravity.CENTER);
        box.addView(t, lpWrap());
        space(box, 6);
        TextView s = tv("Buscando as notícias do site, só um instante…", 14, pal.secondary, false, false);
        s.setGravity(Gravity.CENTER);
        box.addView(s, lpWrap());
        FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        fl.leftMargin = dp(32); fl.rightMargin = dp(32);
        overlay.addView(box, fl);
        overlay.setVisibility(View.VISIBLE);
        overlay.setClickable(true);
    }

    private void hideLoading() { overlay.setVisibility(View.GONE); overlay.removeAllViews(); }

    // ---------- Renderização principal ----------
    private void render() {
        contentHost.removeAllViews();
        contentHost.setBackgroundColor(pal.bg);
        bottomBar.removeAllViews();
        if (!prefs.getBoolean("onboarded", false)) {
            bottomBar.setVisibility(View.GONE);
            contentHost.addView(scrollWith(onboardingPage()),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return;
        }
        if (reading != null) {
            bottomBar.setVisibility(View.GONE);
            contentHost.addView(readerScreen(),
                lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return;
        }
        bottomBar.setVisibility(View.VISIBLE);
        buildBottomBar();
        LinearLayout page;
        switch (tab) {
            case 1: page = sitesPage(); break;
            case 2: page = savedPage(); break;
            case 3: page = addPage(); break;
            default: page = newsPage(); break;
        }
        contentHost.addView(scrollWith(page),
            lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildBottomBar() {
        bottomBar.setBackgroundColor(pal.surface);
        bottomBar.setPadding(0, dp(6), 0, dp(10));
        String[] icons = {"📰", "📡", "🔖", "＋"};
        String[] labels = {"Notícias", "Meus sites", "Salvos", "Adicionar"};
        for (int i = 0; i < 4; i++) {
            final int index = i;
            FrameLayout cell = new FrameLayout(this);
            LinearLayout inner = new LinearLayout(this);
            inner.setOrientation(LinearLayout.VERTICAL);
            inner.setGravity(Gravity.CENTER);
            int color = tab == i ? pal.accent : pal.secondary;
            TextView icon = tv(icons[i], 20, color, false, false);
            icon.setGravity(Gravity.CENTER);
            inner.addView(icon, lpWrap());
            TextView label = tv(labels[i], 12, color, tab == i, false);
            label.setGravity(Gravity.CENTER);
            inner.addView(label, lpWrap());
            cell.addView(inner, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            if (i == 0 && unreadCount() > 0) {
                TextView badge = tv(unreadCount() > 99 ? "99+" : String.valueOf(unreadCount()),
                    10, 0xFFFFFFFF, true, false);
                badge.setGravity(Gravity.CENTER);
                badge.setPadding(dp(6), dp(1), dp(6), dp(1));
                badge.setBackground(shape(pal.accent, 0, 999));
                FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                bl.leftMargin = dp(34);
                cell.addView(badge, bl);
            }
            cell.setClickable(true);
            cell.setOnClickListener(v -> { tab = index; visibleLimit = 60; render(); });
            bottomBar.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    private LinearLayout headerRow(String title) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = tv(title, 34, pal.text, true, true);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView dark = pill(pal.dark ? "☀ Claro" : "🌙 Escuro", pal.surfaceAlt, pal.text, pal.border);
        dark.setTextSize(13);
        dark.setOnClickListener(v -> toggleDark());
        row.addView(dark, lpWrap());
        return row;
    }

    // ---------- Apresentação ----------
    private LinearLayout onboardingPage() {
        LinearLayout page = page();
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        space(page, 24);
        TextView icon = tv("🗞️", 56, pal.accent, false, false);
        icon.setGravity(Gravity.CENTER);
        page.addView(icon, lpWrap());
        space(page, 12);
        TextView title = tv("Leitor de Notícias", 32, pal.text, true, true);
        title.setGravity(Gravity.CENTER);
        page.addView(title, lpWrap());
        space(page, 10);
        TextView sub = tv("Todas as suas notícias num só lugar, do seu jeito.", 16, pal.secondary, false, false);
        sub.setGravity(Gravity.CENTER);
        page.addView(sub, lpWrap());
        space(page, 24);

        String[][] features = {
            {"🌐", "Qualquer site", "Cole o endereço de qualquer site de notícias e ele entra na sua lista."},
            {"📖", "Leia sem sair do aplicativo", "Texto completo, tamanho da letra ajustável e modo escuro."},
            {"🔊", "Ouça as notícias", "O aplicativo lê a notícia em voz alta, em português."},
            {"✨", "Resumo rápido", "Um resumo curto para você entender a notícia em segundos."},
            {"⭐", "Favoritos e ler depois", "Guarde as notícias importantes para quando quiser."},
            {"🔄", "Atualização automática", "As notícias novas chegam sozinhas, várias vezes ao dia."},
        };
        for (String[] f : features) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setPadding(dp(16), dp(14), dp(16), dp(14));
            card.setBackground(shape(pal.surface, pal.border, 14));
            TextView ic = tv(f[0], 22, pal.accent, false, false);
            card.addView(ic, lp(dp(40), ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(tv(f[1], 16, pal.text, true, false), lpWrap());
            space(texts, 2);
            texts.addView(tv(f[2], 14, pal.secondary, false, false), lpWrap());
            card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            page.addView(card, lpMatch());
            space(page, 10);
        }
        space(page, 8);
        TextView notifTitle = tv("Quer receber aviso quando chegarem notícias novas?",
            16, pal.text, true, false);
        notifTitle.setGravity(Gravity.CENTER);
        page.addView(notifTitle, lpWrap());
        space(page, 14);
        TextView yes = pill("🔔 Ativar notificações", pal.accent, pal.onAccent, 0);
        yes.setTextSize(16);
        yes.setPadding(dp(24), dp(14), dp(24), dp(14));
        yes.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
            }
            finishOnboarding();
        });
        page.addView(yes, lpMatch());
        space(page, 10);
        TextView no = pill("Agora não", pal.surface, pal.text, pal.border);
        no.setTextSize(16);
        no.setPadding(dp(24), dp(14), dp(24), dp(14));
        no.setOnClickListener(v -> finishOnboarding());
        page.addView(no, lpMatch());
        return page;
    }

    private void finishOnboarding() {
        prefs.edit().putBoolean("onboarded", true).apply();
        tab = 0;
        render();
    }

    // ---------- Tela Notícias ----------
    private LinearLayout newsPage() {
        LinearLayout page = page();
        String today = new SimpleDateFormat("EEEE, d 'de' MMMM", new Locale("pt", "BR")).format(new Date());
        page.addView(tv(today, 14, pal.secondary, true, false), lpWrap());
        space(page, 6);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(tv("Suas notícias", 34, pal.text, true, true),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView dark = pill(pal.dark ? "☀ Claro" : "🌙 Escuro", pal.surfaceAlt, pal.text, pal.border);
        dark.setTextSize(13);
        dark.setOnClickListener(v -> toggleDark());
        row.addView(dark, lpWrap());
        space(page, 0);
        page.addView(row, lpMatch());
        space(page, 10);
        TextView update = pill(busy ? "Atualizando…" : "⟳ Atualizar", pal.ink, pal.onInk, 0);
        update.setOnClickListener(v -> refreshAll(true));
        page.addView(update, lpWrap());
        space(page, 12);
        int unread = unreadCount();
        page.addView(tv(unread == 0 ? "Tudo lido por aqui." :
            unread + (unread == 1 ? " notícia não lida" : " notícias não lidas"),
            14, unread == 0 ? pal.secondary : pal.accent, unread > 0, false), lpWrap());
        long last = prefs.getLong("last_refresh", 0);
        if (last > 0) {
            space(page, 2);
            page.addView(tv("Atualizado às " + new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(last)),
                13, pal.secondary, false, false), lpWrap());
        }
        space(page, 14);

        EditText search = new EditText(this);
        search.setHint("🔎 Buscar nas notícias…");
        search.setText(query);
        search.setTextColor(pal.text);
        search.setHintTextColor(pal.secondary);
        search.setTextSize(16);
        search.setSingleLine(true);
        search.setPadding(dp(18), dp(12), dp(18), dp(12));
        search.setBackground(shape(pal.surface, pal.border, 999));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                String q = s.toString();
                if (!q.equals(query)) { query = q; visibleLimit = 60; render(); restoreSearchFocus(); }
            }
        });
        page.addView(search, lpMatch());
        space(page, 14);

        // Chips de filtro (quebram em linhas)
        LinearLayout chipRow = null;
        List<String> filters = new ArrayList<>();
        filters.add("Todas");
        filters.add("Não lidas");
        for (Engine.Site s : sites) filters.add(s.name);
        int used = 0;
        for (String f : filters) {
            String label = f.equals("Não lidas") ? "Não lidas (" + unread + ")" :
                (f.equals("Todas") ? f : f + " · " + unreadOf(f));
            boolean active = filter.equals(f);
            TextView chip = pill(label, active ? pal.ink : pal.surface,
                active ? pal.onInk : pal.text, active ? 0 : pal.border);
            chip.setTextSize(13);
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            chip.setOnClickListener(v -> { filter = f; visibleLimit = 60; render(); });
            int w = label.length() * 8 + 40;
            if (chipRow == null || used + w > 340) {
                chipRow = new LinearLayout(this);
                chipRow.setOrientation(LinearLayout.HORIZONTAL);
                page.addView(chipRow, lpMatch());
                space(page, 8);
                used = 0;
            }
            LinearLayout.LayoutParams cl = lpWrap();
            cl.rightMargin = dp(8);
            chipRow.addView(chip, cl);
            used += w;
        }
        if (unread > 0) {
            TextView markAll = tv(filter.equals("Todas") || filter.equals("Não lidas")
                ? "✓✓ Marcar tudo como lido" : "✓✓ Marcar este site como lido",
                14, pal.secondary, true, false);
            markAll.setPadding(0, dp(6), 0, dp(6));
            markAll.setClickable(true);
            markAll.setOnClickListener(v -> {
                for (Engine.Article a : articles) {
                    // Quem ele começou a ler fica em Continuar lendo até ele confirmar.
                    if ((filter.equals("Todas") || filter.equals("Não lidas") || a.site.equals(filter))
                            && !(a.started && !a.read)) a.read = true;
                }
                saveData(); render();
            });
            page.addView(markAll, lpWrap());
        }
        space(page, 8);

        if (filter.equals("Todas") && query.isEmpty()) {
            List<Engine.Article> continuing = continuingArticles();
            if (!continuing.isEmpty()) {
                page.addView(tv("Continuar lendo", 22, pal.text, true, true), lpWrap());
                space(page, 4);
                page.addView(tv("Notícias que você começou e ainda não terminou. Elas só saem daqui quando você confirma que terminou de ler.",
                    14, pal.secondary, false, false), lpMatch());
                space(page, 10);
                for (Engine.Article a : continuing) {
                    page.addView(continuingCard(a), lpMatch());
                    space(page, 10);
                }
                space(page, 6);
            }
        }

        List<Engine.Article> visible = visibleArticles();
        if (sites.isEmpty()) {
            page.addView(emptyState("📰", "Nenhum site ainda",
                "Adicione o primeiro site e as notícias começam a chegar aqui.",
                "Adicionar meu primeiro site", () -> { tab = 3; render(); }), lpMatch());
        } else if (visible.isEmpty()) {
            page.addView(emptyState("🔎", "Nada encontrado",
                query.isEmpty() ? "Nenhuma notícia neste filtro por enquanto." :
                    "Nenhuma notícia com “" + query + "”.",
                null, null), lpMatch());
        } else {
            boolean showFeatured = filter.equals("Todas") && query.isEmpty();
            int start = 0;
            if (showFeatured) {
                page.addView(featuredCard(visible.get(0)), lpMatch());
                start = 1;
            }
            int shown = Math.min(visible.size(), start + visibleLimit);
            for (int i = start; i < shown; i++) {
                page.addView(articleRow(visible.get(i)), lpMatch());
            }
            if (shown < visible.size()) {
                space(page, 16);
                TextView more = pill("Mostrar mais notícias (" +
                    (visible.size() - shown) + " restantes)", pal.ink, pal.onInk, 0);
                more.setTextSize(15);
                more.setPadding(dp(22), dp(13), dp(22), dp(13));
                more.setOnClickListener(v -> { visibleLimit += 60; render(); });
                page.addView(more, lpMatch());
            }
        }
        return page;
    }

    private void restoreSearchFocus() {
        contentHost.post(() -> {
            View v = findEditText(contentHost);
            if (v != null) {
                v.requestFocus();
                EditText et = (EditText) v;
                et.setSelection(et.getText().length());
            }
        });
    }

    private View findEditText(View v) {
        if (v instanceof EditText) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findEditText(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private List<Engine.Article> visibleArticles() {
        List<Engine.Article> out = new ArrayList<>();
        String q = query.trim().toLowerCase(new Locale("pt", "BR"));
        for (Engine.Article a : articles) {
            // Começadas e não terminadas moram em Continuar lendo (sem duplicar);
            // a busca ainda encontra, para ele recuperar qualquer uma.
            if (q.isEmpty() && a.started && !a.read) continue;
            if (filter.equals("Não lidas") && a.read) continue;
            if (!filter.equals("Todas") && !filter.equals("Não lidas") && !a.site.equals(filter)) continue;
            if (!q.isEmpty() && !(a.title + " " + a.summary + " " + a.site)
                    .toLowerCase(new Locale("pt", "BR")).contains(q)) continue;
            out.add(a);
        }
        Engine.sortArticles(out);
        return out;
    }

    private LinearLayout emptyState(String icon, String title, String text,
                                    String button, Runnable action) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(24), dp(40), dp(24), dp(40));
        TextView ic = tv(icon, 44, pal.secondary, false, false);
        ic.setGravity(Gravity.CENTER);
        box.addView(ic, lpWrap());
        space(box, 12);
        TextView t = tv(title, 24, pal.text, true, true);
        t.setGravity(Gravity.CENTER);
        box.addView(t, lpWrap());
        space(box, 8);
        TextView s = tv(text, 15, pal.secondary, false, false);
        s.setGravity(Gravity.CENTER);
        box.addView(s, lpWrap());
        if (button != null) {
            space(box, 18);
            TextView b = pill(button, pal.accent, pal.onAccent, 0);
            b.setTextSize(15);
            b.setPadding(dp(22), dp(13), dp(22), dp(13));
            b.setOnClickListener(v -> action.run());
            box.addView(b, lpWrap());
        }
        return box;
    }

    private TextView metaLine(Engine.Article a) {
        String when = relativeDate(a.date);
        String text = (a.read ? "" : "● ") + a.site.toUpperCase(new Locale("pt", "BR")) +
            (when.isEmpty() ? "" : "  ·  " + when) +
            (a.started && !a.read ? "  ·  lendo · " + progressPercent(a) + "%" : "");
        TextView meta = tv(text, 12, a.read ? pal.secondary : pal.accent, true, false);
        return meta;
    }

    private String relativeDate(String raw) {
        long when = Engine.dateMillis(raw);
        if (when <= 0) return "";
        long diff = System.currentTimeMillis() - when;
        if (diff < 60_000 && diff >= -60_000) return "agora mesmo";
        if (diff >= 0 && diff < 3_600_000) return "há " + Math.max(1, diff / 60_000) + " min";
        if (diff >= 0 && diff < 86_400_000) return "há " + (diff / 3_600_000) + " h";
        return new SimpleDateFormat("d 'de' MMM, HH:mm", new Locale("pt", "BR")).format(new Date(when));
    }

    private LinearLayout continuingCard(Engine.Article a) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(shape(pal.surface, pal.border, 14));
        card.addView(metaLine(a), lpWrap());
        space(card, 4);
        TextView title = tv(a.title, 18, pal.text, true, true);
        title.setLineSpacing(0, 1.2f);
        card.addView(title, lpMatch());
        space(card, 10);
        // Barra de progresso: onde ele parou.
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(shape(pal.surfaceAlt, 0, 999));
        int pct = progressPercent(a);
        View fill = new View(this);
        fill.setBackground(shape(pal.accent, 0, 999));
        track.addView(fill, new LinearLayout.LayoutParams(0, dp(8), Math.max(1, pct)));
        View rest = new View(this);
        track.addView(rest, new LinearLayout.LayoutParams(0, dp(8), Math.max(1, 100 - pct)));
        card.addView(track, lpMatch());
        space(card, 10);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(tv("Você parou em " + pct + "%", 14, pal.secondary, true, false),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView cont = pill("Continuar", pal.accent, pal.onAccent, 0);
        cont.setOnClickListener(v -> openArticle(a));
        row.addView(cont, lpWrap());
        card.addView(row, lpMatch());
        card.setClickable(true);
        card.setOnClickListener(v -> openArticle(a));
        return card;
    }

    private LinearLayout featuredCard(Engine.Article a) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(pal.bg);
        card.addView(articleImage(a, 200, 14),
            lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(200)));
        space(card, 14);
        card.addView(metaLine(a), lpWrap());
        space(card, 6);
        TextView title = tv(a.title, 28, a.read ? pal.secondary : pal.text, true, true);
        title.setLineSpacing(0, 1.15f);
        card.addView(title, lpMatch());
        if (!a.summary.isEmpty()) {
            space(card, 8);
            TextView sum = tv(a.summary, 16, pal.secondary, false, false);
            sum.setMaxLines(3);
            sum.setLineSpacing(0, 1.35f);
            card.addView(sum, lpMatch());
        }
        space(card, 14);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        TextView readNow = tv("Ler agora →", 15, pal.accent, true, false);
        readNow.setClickable(true);
        readNow.setOnClickListener(v -> openArticle(a));
        actions.addView(readNow, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        actions.addView(quickAction(a.favorite ? "★" : "☆", a.favorite ? 0xFFF59E0B : pal.secondary,
            () -> { a.favorite = !a.favorite; saveData(); render(); }), lpWrap());
        actions.addView(quickAction(a.saved ? "🔖" : "🏷️", a.saved ? pal.accent : pal.secondary,
            () -> { a.saved = !a.saved; saveData(); render(); }), lpWrap());
        actions.addView(quickAction("↗", pal.secondary, () -> shareArticle(a)), lpWrap());
        card.addView(actions, lpMatch());
        space(card, 16);
        View divider = new View(this);
        divider.setBackgroundColor(pal.ink);
        card.addView(divider, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));
        card.setClickable(true);
        card.setOnClickListener(v -> openArticle(a));
        return card;
    }

    private TextView quickAction(String icon, int color, Runnable action) {
        TextView b = tv(icon, 19, color, false, false);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(8), dp(6), dp(8), dp(6));
        b.setClickable(true);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private LinearLayout articleRow(Engine.Article a) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(16), 0, dp(16));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(metaLine(a), lpWrap());
        space(texts, 4);
        TextView title = tv(a.title, 18, a.read ? pal.secondary : pal.text, true, true);
        title.setLineSpacing(0, 1.2f);
        texts.addView(title, lpMatch());
        if (!a.summary.isEmpty()) {
            space(texts, 4);
            TextView sum = tv(a.summary, 14, pal.secondary, false, false);
            sum.setMaxLines(2);
            sum.setLineSpacing(0, 1.3f);
            texts.addView(sum, lpMatch());
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams il = lp(dp(96), dp(80));
        il.leftMargin = dp(12);
        row.addView(articleImage(a, 80, 8), il);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.addView(quickAction(a.favorite ? "★" : "☆", a.favorite ? 0xFFF59E0B : pal.secondary,
            () -> { a.favorite = !a.favorite; saveData(); render(); }), lpWrap());
        actions.addView(quickAction(a.saved ? "🔖" : "🏷️", a.saved ? pal.accent : pal.secondary,
            () -> { a.saved = !a.saved; saveData(); render(); }), lpWrap());
        actions.addView(quickAction("↗", pal.secondary, () -> shareArticle(a)), lpWrap());
        row.addView(actions, lpWrap());
        row.setClickable(true);
        row.setOnClickListener(v -> openArticle(a));
        wrap.addView(row, lpMatch());
        View divider = new View(this);
        divider.setBackgroundColor(pal.border);
        wrap.addView(divider, lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        return wrap;
    }

    private void openArticle(Engine.Article a) {
        // Abrir NÃO marca como lida: entra em Continuar lendo e só sai de lá
        // quando ele confirma em "Terminei de ler".
        if (!a.read) { a.started = true; a.openedAt = System.currentTimeMillis(); }
        confirmFinish = false;
        saveData();
        reading = a;
        render();
    }

    private int progressPercent(Engine.Article a) {
        return (int) Math.round(Math.max(0, Math.min(1, a.progress)) * 100);
    }

    private List<Engine.Article> continuingArticles() {
        List<Engine.Article> out = new ArrayList<>();
        for (Engine.Article a : articles) if (a.started && !a.read) out.add(a);
        java.util.Collections.sort(out, (x, y) -> Long.compare(y.openedAt, x.openedAt));
        return out;
    }

    /** Fecha a notícia sem marcar lida: fica guardada em Continuar lendo. */
    private void continueLater() {
        stopSpeech();
        Engine.Article a = reading;
        reading = null;
        confirmFinish = false;
        saveData();
        render();
        if (a != null && a.started && !a.read)
            toast("Guardada em Continuar lendo, em " + progressPercent(a) + "%");
    }

    /** Ele confirmou que terminou: marca lida (vai para o fim da fila). */
    private void finishReading() {
        stopSpeech();
        Engine.Article a = reading;
        if (a != null) { a.read = true; a.started = false; a.progress = 1; }
        reading = null;
        confirmFinish = false;
        saveData();
        render();
        toast("Pronto! Você confirmou que terminou. A notícia saiu de Continuar lendo.");
    }

    /** Volta uma notícia já lida para Continuar lendo. */
    private void backToContinuing(Engine.Article a) {
        a.read = false;
        a.started = true;
        if (a.progress >= 1) a.progress = 0;
        a.openedAt = System.currentTimeMillis();
        confirmFinish = false;
        saveData();
        render();
        toast("Voltou para Continuar lendo.");
    }

    private void shareArticle(Engine.Article a) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_SUBJECT, a.title);
        intent.putExtra(Intent.EXTRA_TEXT, a.title + "\n" + a.link);
        startActivity(Intent.createChooser(intent, "Compartilhar notícia"));
    }

    // ---------- Tela Meus sites (limpa, igual ao print aprovado) ----------
    private LinearLayout sitesPage() {
        LinearLayout page = page();
        page.addView(headerRow("Meus sites"), lpMatch());
        space(page, 8);
        page.addView(tv(sites.size() + (sites.size() == 1 ? " site" : " sites") +
            " na sua lista. As notícias novas são buscadas ao abrir o aplicativo, a cada 30 minutos e quando você toca em Atualizar.",
            14, pal.secondary, false, false), lpMatch());
        space(page, 20);
        if (sites.isEmpty()) {
            page.addView(emptyState("📡", "Nenhum site ainda",
                "Quando você adicionar sites, eles aparecem aqui.",
                "Adicionar um site", () -> { tab = 3; render(); }), lpMatch());
        }
        for (Engine.Site s : sites) {
            page.addView(siteCard(s), lpMatch());
            space(page, 12);
        }
        // OPML
        LinearLayout opml = new LinearLayout(this);
        opml.setOrientation(LinearLayout.VERTICAL);
        opml.setPadding(dp(16), dp(16), dp(16), dp(16));
        opml.setBackground(shape(pal.surface, pal.border, 14));
        opml.addView(tv("Trazer sites de outro leitor", 20, pal.text, true, true), lpWrap());
        space(opml, 6);
        opml.addView(tv("Importe ou baixe sua lista de sites em arquivo OPML.",
            14, pal.secondary, false, false), lpMatch());
        space(opml, 14);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView imp = pill("Importar OPML", pal.ink, pal.onInk, 0);
        imp.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.setType("*/*");
            startActivityForResult(intent, 41);
        });
        row.addView(imp, lpWrap());
        TextView exp = pill("Baixar minha lista", pal.surface, pal.text, pal.border);
        LinearLayout.LayoutParams el = lpWrap(); el.leftMargin = dp(8);
        exp.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.setType("text/x-opml");
            intent.putExtra(Intent.EXTRA_TITLE, "meus-sites.opml");
            startActivityForResult(intent, 42);
        });
        row.addView(exp, el);
        opml.addView(row, lpMatch());
        page.addView(opml, lpMatch());
        return page;
    }

    private LinearLayout siteCard(Engine.Site s) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(shape(pal.surface, pal.border, 14));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView avatar = tv(s.name.isEmpty() ? "?" : s.name.substring(0, 1).toUpperCase(),
            18, pal.accent, true, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(shape(pal.surfaceAlt, 0, 999));
        head.addView(avatar, lp(dp(44), dp(44)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tl.leftMargin = dp(12);
        texts.addView(tv(s.name, 18, pal.text, true, true), lpWrap());
        space(texts, 2);
        String domain = Engine.domainOf(s.pageUrl);
        texts.addView(tv(domain + (s.category == null || s.category.isEmpty() ? "" : " · " + s.category),
            14, pal.secondary, false, false), lpWrap());
        head.addView(texts, tl);
        head.setClickable(true);
        head.setOnClickListener(v -> { filter = s.name; tab = 0; render(); });
        card.addView(head, lpMatch());
        space(card, 10);
        int unread = unreadOf(s.name);
        card.addView(tv(countOf(s.name) + " notícias guardadas" +
            (unread > 0 ? " · " + unread + " não lidas" : ""),
            14, unread > 0 ? pal.accent : pal.secondary, unread > 0, false), lpWrap());
        if (s.updatedAt > 0) {
            space(card, 2);
            card.addView(tv("Atualizado às " +
                new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(s.updatedAt)),
                12, pal.secondary, false, false), lpWrap());
        }

        if (s.name.equals(editingSite)) {
            space(card, 14);
            EditText nameField = field("Nome do site", s.name);
            card.addView(nameField, lpMatch());
            space(card, 8);
            EditText catField = field("Categoria", s.category == null ? "" : s.category);
            card.addView(catField, lpMatch());
            space(card, 12);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView save = pill("Salvar", pal.ink, pal.onInk, 0);
            save.setOnClickListener(v -> {
                String newName = nameField.getText().toString().trim();
                if (!newName.isEmpty() && !newName.equals(s.name)) {
                    for (Engine.Article a : articles) if (a.site.equals(s.name)) a.site = newName;
                    if (filter.equals(s.name)) filter = newName;
                    s.name = newName;
                }
                s.category = catField.getText().toString().trim();
                editingSite = null;
                saveData(); render();
            });
            row.addView(save, lpWrap());
            TextView cancel = pill("Cancelar", pal.surface, pal.text, pal.border);
            LinearLayout.LayoutParams cl = lpWrap(); cl.leftMargin = dp(8);
            cancel.setOnClickListener(v -> { editingSite = null; render(); });
            row.addView(cancel, cl);
            card.addView(row, lpMatch());
            return card;
        }

        if (s.name.equals(removingSite)) {
            space(card, 14);
            card.addView(tv("Remover " + s.name + " e as notícias guardadas dele?",
                15, pal.text, true, false), lpMatch());
            space(card, 12);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView yes = pill("Sim, remover", pal.accent, pal.onAccent, 0);
            yes.setOnClickListener(v -> {
                sites.remove(s);
                java.util.Iterator<Engine.Article> it = articles.iterator();
                while (it.hasNext()) if (it.next().site.equals(s.name)) it.remove();
                if (filter.equals(s.name)) filter = "Todas";
                removingSite = null;
                saveData(); render();
                toast(s.name + " removido.");
            });
            row.addView(yes, lpWrap());
            TextView cancel = pill("Cancelar", pal.surface, pal.text, pal.border);
            LinearLayout.LayoutParams cl = lpWrap(); cl.leftMargin = dp(8);
            cancel.setOnClickListener(v -> { removingSite = null; render(); });
            row.addView(cancel, cl);
            card.addView(row, lpMatch());
            return card;
        }

        space(card, 14);
        View divider = new View(this);
        divider.setBackgroundColor(pal.border);
        card.addView(divider, lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        space(card, 12);
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        TextView view = pill("Ver notícias", pal.accent, pal.onAccent, 0);
        view.setOnClickListener(v -> { filter = s.name; tab = 0; render(); });
        row1.addView(view, lpWrap());
        TextView upd = pill("⟳ Atualizar", pal.surfaceAlt, pal.text, 0);
        LinearLayout.LayoutParams ul = lpWrap(); ul.leftMargin = dp(8);
        upd.setOnClickListener(v -> refreshSite(s));
        row1.addView(upd, ul);
        card.addView(row1, lpMatch());
        space(card, 8);
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        TextView mark = pill("✓ Marcar lidas", pal.surfaceAlt, pal.text, 0);
        mark.setOnClickListener(v -> {
            for (Engine.Article a : articles) if (a.site.equals(s.name) && !(a.started && !a.read)) a.read = true;
            saveData(); render();
        });
        row2.addView(mark, lpWrap());
        TextView edit = pill("Editar", pal.surfaceAlt, pal.text, 0);
        LinearLayout.LayoutParams edl = lpWrap(); edl.leftMargin = dp(8);
        edit.setOnClickListener(v -> { editingSite = s.name; removingSite = null; render(); });
        row2.addView(edit, edl);
        TextView remove = pill("🗑 Remover", pal.surfaceAlt, pal.accent, 0);
        LinearLayout.LayoutParams rl = lpWrap(); rl.leftMargin = dp(8);
        remove.setOnClickListener(v -> { removingSite = s.name; editingSite = null; render(); });
        row2.addView(remove, rl);
        card.addView(row2, lpMatch());
        return card;
    }

    private EditText field(String hint, String value) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value);
        et.setTextColor(pal.text);
        et.setHintTextColor(pal.secondary);
        et.setTextSize(16);
        et.setSingleLine(true);
        et.setPadding(dp(18), dp(12), dp(18), dp(12));
        et.setBackground(shape(pal.bg, pal.border, 999));
        return et;
    }

    // ---------- Tela Salvos ----------
    private LinearLayout savedPage() {
        LinearLayout page = page();
        page.addView(headerRow("Salvos"), lpMatch());
        space(page, 8);
        page.addView(tv("Suas notícias favoritas e as que você guardou para ler depois.",
            14, pal.secondary, false, false), lpMatch());
        space(page, 18);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[] labels = {"★ Favoritos", "🔖 Ler depois"};
        for (int i = 0; i < 2; i++) {
            final int index = i;
            boolean active = savedTab == i;
            TextView chip = pill(labels[i], active ? pal.ink : pal.surface,
                active ? pal.onInk : pal.text, active ? 0 : pal.border);
            chip.setOnClickListener(v -> { savedTab = index; render(); });
            LinearLayout.LayoutParams cl = lpWrap(); cl.rightMargin = dp(8);
            chips.addView(chip, cl);
        }
        page.addView(chips, lpMatch());
        space(page, 8);
        List<Engine.Article> list = new ArrayList<>();
        for (Engine.Article a : articles) {
            if (savedTab == 0 && a.favorite) list.add(a);
            if (savedTab == 1 && a.saved) list.add(a);
        }
        Engine.sortArticles(list);
        if (list.isEmpty()) {
            page.addView(emptyState(savedTab == 0 ? "⭐" : "🔖",
                savedTab == 0 ? "Nenhum favorito ainda" : "Nada para ler depois",
                savedTab == 0 ? "Toque na estrela de uma notícia para ela aparecer aqui." :
                    "Toque no marcador de uma notícia para guardar para depois.",
                null, null), lpMatch());
        } else {
            for (Engine.Article a : list) page.addView(articleRow(a), lpMatch());
        }
        return page;
    }

    // ---------- Tela Adicionar ----------
    private LinearLayout addPage() {
        LinearLayout page = page();
        page.addView(headerRow("Adicionar site"), lpMatch());
        space(page, 8);
        page.addView(tv("Cole o endereço de qualquer site de notícias, como canaltech.com.br. Ao adicionar, o aplicativo já puxa todas as notícias direto do site, mesmo se ele não tiver feed.",
            14, pal.secondary, false, false), lpMatch());
        space(page, 20);
        page.addView(tv("Endereço do site ou do feed", 14, pal.text, true, false), lpWrap());
        space(page, 8);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        EditText input = field("ex.: cnnbrasil.com.br", "");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        row.addView(input, lpMatch());
        space(row, 10);
        TextView searchBtn = pill("Adicionar e puxar todas as notícias", pal.accent, pal.onAccent, 0);
        searchBtn.setTextSize(16);
        searchBtn.setPadding(dp(22), dp(14), dp(22), dp(14));
        LinearLayout.LayoutParams bl = lpMatch();
        searchBtn.setOnClickListener(v -> {
            String url = input.getText().toString().trim();
            if (url.isEmpty()) { toast("Cole o endereço do site primeiro."); return; }
            addSiteDirect(url, "", "");
        });
        row.addView(searchBtn, bl);
        page.addView(row, lpMatch());
        if (!addError.isEmpty()) {
            space(page, 10);
            page.addView(tv(addError, 14, pal.accent, false, false), lpMatch());
        }
        space(page, 28);
        page.addView(tv("Sugestões para você", 24, pal.text, true, true), lpWrap());
        space(page, 4);
        page.addView(tv("Toque em Adicionar e as notícias já começam a chegar.",
            14, pal.secondary, false, false), lpMatch());
        space(page, 16);
        for (String[] sug : SUGGESTIONS) {
            page.addView(suggestionCard(sug), lpMatch());
            space(page, 12);
        }
        return page;
    }

    private boolean alreadyAdded(String name, String url) {
        for (Engine.Site s : sites) {
            if (s.name.equalsIgnoreCase(name)) return true;
            if (Engine.domainOf(s.pageUrl).equals(Engine.domainOf(Engine.normalizeUrl(url)))) return true;
        }
        return false;
    }

    private LinearLayout suggestionCard(String[] sug) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(shape(pal.surface, pal.border, 14));
        TextView avatar = tv(sug[0].substring(0, 1), 18, pal.accent, true, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(shape(pal.surfaceAlt, 0, 999));
        card.addView(avatar, lp(dp(44), dp(44)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tl.leftMargin = dp(12); tl.rightMargin = dp(12);
        texts.addView(tv(sug[0], 18, pal.text, true, true), lpWrap());
        space(texts, 2);
        texts.addView(tv(sug[2], 14, pal.secondary, false, false), lpWrap());
        space(texts, 2);
        texts.addView(tv(sug[3].toUpperCase(new Locale("pt", "BR")), 12, pal.secondary, true, false), lpWrap());
        card.addView(texts, tl);
        boolean added = alreadyAdded(sug[0], sug[1]);
        TextView btn = added
            ? pill("✓ Na lista", pal.surfaceAlt, pal.secondary, 0)
            : pill("＋ Adicionar", pal.accent, pal.onAccent, 0);
        if (!added) btn.setOnClickListener(v -> addSiteDirect(sug[1], sug[0], sug[3]));
        card.addView(btn, lpWrap());
        return card;
    }

    private void addSiteDirect(String url, String name, String category) {
        if (busy) { toast("Atualizando as notícias… tente de novo em instantes."); return; }
        busy = true;
        addError = "";
        showLoading(name.isEmpty() ? "Adicionando e puxando todas as notícias…" :
            "Adicionando " + name + "…");
        io.execute(() -> {
            try {
                Engine.Found found = Engine.discover(url);
                if (!name.isEmpty()) {
                    found.site.name = name;
                    for (Engine.Article a : found.articles) a.site = name;
                }
                found.site.category = category;
                runOnUiThread(() -> { busy = false; hideLoading(); confirmAdd(found, category); });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    busy = false; hideLoading();
                    addError = "Não consegui ler esse endereço. Confira se está certinho e tente de novo.";
                    render();
                });
            }
        });
    }

    private void confirmAdd(Engine.Found found, String category) {
        showLoading("Adicionando site…");
        root.postDelayed(() -> runOnUiThread(() -> {
            hideLoading();
            if (!alreadyAdded(found.site.name, found.site.pageUrl)) {
                if (found.site.category == null || found.site.category.isEmpty())
                    found.site.category = category;
                found.site.updatedAt = System.currentTimeMillis();
                sites.add(found.site);
                mergeArticles(found.articles);
                saveData();
                toast(found.site.name + " adicionado! " + found.articles.size() + " notícias chegaram.");
            } else {
                toast(found.site.name + " já está na sua lista.");
            }
            filter = found.site.name;
            visibleLimit = 60;
            tab = 0;
            render();
        }), 350);
    }

    // ---------- Tela de leitura (barra fixa no topo, fora da rolagem) ----------
    private LinearLayout readerScreen() {
        Engine.Article a = reading;
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(pal.bg);

        // Barra superior: primeiro filho da coluna, sempre no topo.
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(pal.surface);
        bar.setPadding(dp(8), dp(8), dp(8), dp(8));
        TextView back = tv("‹ Voltar", 16, pal.text, true, false);
        back.setPadding(dp(10), dp(10), dp(10), dp(10));
        back.setClickable(true);
        back.setOnClickListener(v -> continueLater());
        bar.addView(back, lpWrap());
        View spacer = new View(this);
        bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        float scale = prefs.getFloat("font_scale", 1f);
        TextView smaller = barButton("A−", pal.text, () -> setFontScale(scale - 0.1f));
        bar.addView(smaller, lpWrap());
        TextView bigger = barButton("A+", pal.text, () -> setFontScale(scale + 0.1f));
        bar.addView(bigger, lpWrap());
        bar.addView(barButton("↗", pal.text, () -> shareArticle(a)), lpWrap());
        bar.addView(barButton(a.favorite ? "♥" : "♡", a.favorite ? pal.accent : pal.text,
            () -> { a.favorite = !a.favorite; saveData(); render(); }), lpWrap());
        bar.addView(barButton(a.saved ? "🔖" : "🏷️", a.saved ? pal.accent : pal.text,
            () -> { a.saved = !a.saved; saveData(); render(); }), lpWrap());
        screen.addView(bar, lpMatch());
        View barDivider = new View(this);
        barDivider.setBackgroundColor(pal.border);
        screen.addView(barDivider, lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));

        LinearLayout page = page();
        TextView meta = tv(a.site.toUpperCase(new Locale("pt", "BR")) +
            (relativeDate(a.date).isEmpty() ? "" : "  ·  " + relativeDate(a.date)),
            12, pal.accent, true, false);
        page.addView(meta, lpWrap());
        space(page, 10);
        TextView title = tv(a.title, 30, pal.text, true, true);
        title.setLineSpacing(0, 1.18f);
        page.addView(title, lpMatch());
        if (!a.summary.isEmpty()) {
            space(page, 12);
            TextView lead = tv(a.summary, 18, pal.secondary, false, true);
            lead.setTypeface(Typeface.SERIF, Typeface.ITALIC);
            lead.setLineSpacing(0, 1.45f);
            page.addView(lead, lpMatch());
        }
        space(page, 18);
        page.addView(articleImage(a, 210, 14),
            lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(210)));
        space(page, 18);

        LinearLayout actions1 = new LinearLayout(this);
        actions1.setOrientation(LinearLayout.HORIZONTAL);
        TextView listen = pill(speaking ? "⏸ Parar" : "🔊 Ouvir", pal.ink, pal.onInk, 0);
        listen.setOnClickListener(v -> { if (speaking) stopSpeech(); else speakArticle(a); render(); });
        actions1.addView(listen, lpWrap());
        TextView share = pill("↗ Compartilhar", pal.surface, pal.text, pal.border);
        LinearLayout.LayoutParams shl = lpWrap(); shl.leftMargin = dp(8);
        share.setOnClickListener(v -> shareArticle(a));
        actions1.addView(share, shl);
        page.addView(actions1, lpMatch());
        space(page, 8);
        LinearLayout actions2 = new LinearLayout(this);
        actions2.setOrientation(LinearLayout.HORIZONTAL);
        TextView summaryBtn = pill("✨ Resumir", pal.surface, pal.text, pal.border);
        summaryBtn.setOnClickListener(v -> {
            prefs.edit().putString("summary_" + a.link.hashCode(), Engine.localSummary(a)).apply();
            render();
        });
        actions2.addView(summaryBtn, lpWrap());
        TextView openSite = pill("🌐 Abrir no site", pal.surface, pal.text, pal.border);
        LinearLayout.LayoutParams ol = lpWrap(); ol.leftMargin = dp(8);
        openSite.setOnClickListener(v -> openUrl(a.link));
        actions2.addView(openSite, ol);
        page.addView(actions2, lpMatch());

        String summary = prefs.getString("summary_" + a.link.hashCode(), "");
        if (!summary.isEmpty()) {
            space(page, 18);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(16), dp(16), dp(16), dp(16));
            card.setBackground(shape(pal.surface, pal.border, 14));
            card.addView(tv("RESUMO", 13, pal.accent, true, false), lpWrap());
            space(card, 8);
            TextView st = tv(summary, 16, pal.text, false, false);
            st.setLineSpacing(0, 1.5f);
            card.addView(st, lpMatch());
            page.addView(card, lpMatch());
        }

        space(page, 22);
        String body = a.body != null && !a.body.isEmpty() ? a.body : "";
        if (!body.isEmpty()) {
            for (String paragraph : body.split("\n\n")) {
                if (paragraph.trim().isEmpty()) continue;
                TextView p = tv(paragraph.trim(), 19 * scale, pal.text, false, true);
                p.setLineSpacing(0, 1.75f);
                page.addView(p, lpMatch());
                space(page, 20);
            }
        } else {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(16), dp(16), dp(16), dp(16));
            box.setBackground(shape(pal.surfaceAlt, 0, 14));
            box.addView(tv("🕐 A notícia veio resumida do site.", 16, pal.text, true, false), lpWrap());
            space(box, 6);
            box.addView(tv("Quer o texto inteiro da página original?", 14, pal.secondary, false, false), lpMatch());
            space(box, 14);
            TextView fetchBtn = pill(busy ? "Buscando o texto completo…" : "Buscar texto completo",
                pal.accent, pal.onAccent, 0);
            fetchBtn.setOnClickListener(v -> fetchFullText(a));
            box.addView(fetchBtn, lpWrap());
            page.addView(box, lpMatch());
            if (!a.summary.isEmpty()) {
                space(page, 20);
                TextView p = tv(a.summary, 19 * scale, pal.text, false, true);
                p.setLineSpacing(0, 1.75f);
                page.addView(p, lpMatch());
            }
        }

        space(page, 28);
        View divider = new View(this);
        divider.setBackgroundColor(pal.border);
        page.addView(divider, lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        space(page, 18);

        LinearLayout sourceCard = new LinearLayout(this);
        sourceCard.setOrientation(LinearLayout.VERTICAL);
        sourceCard.setPadding(dp(18), dp(18), dp(18), dp(18));
        sourceCard.setBackground(shape(pal.surface, pal.border, 14));
        sourceCard.addView(tv("FONTE DA NOTÍCIA", 12, pal.accent, true, false), lpWrap());
        space(sourceCard, 8);
        sourceCard.addView(tv(a.site, 22, pal.text, true, true), lpMatch());
        space(sourceCard, 6);
        TextView sourceLink = tv(a.link, 14, pal.accent, false, false);
        sourceLink.setPaintFlags(sourceLink.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
        sourceLink.setLineSpacing(0, 1.35f);
        sourceLink.setClickable(true);
        sourceLink.setContentDescription("Abrir a notícia original em " + a.site);
        sourceLink.setOnClickListener(v -> openUrl(a.link));
        sourceCard.addView(sourceLink, lpMatch());
        space(sourceCard, 16);
        TextView viewSite = pill("Abrir notícia no site original ↗", pal.accent, pal.onAccent, 0);
        viewSite.setContentDescription("Abrir a notícia original em " + a.site);
        viewSite.setOnClickListener(v -> openUrl(a.link));
        sourceCard.addView(viewSite, lpWrap());
        page.addView(sourceCard, lpMatch());

        space(page, 16);
        TextView markUnread = pill(a.read ? "Voltar para Continuar lendo" : "Terminei de ler",
            pal.surface, pal.text, pal.border);
        markUnread.setOnClickListener(v -> {
            if (a.read) backToContinuing(a);
            else { confirmFinish = true; render(); }
        });
        page.addView(markUnread, lpWrap());
        space(page, 40);

        ScrollView sv = scrollWith(page);
        screen.addView(sv, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        // Guarda onde ele parou a cada rolagem e reabre no ponto exato.
        sv.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            int max = page.getHeight() - sv.getHeight();
            if (max > 0 && !a.read) {
                a.progress = Math.max(0, Math.min(1, (double) y / max));
                saveDataSoon();
            }
        });
        if (!a.read && a.progress > 0) {
            sv.post(() -> {
                int max = page.getHeight() - sv.getHeight();
                if (max > 0) sv.scrollTo(0, (int) Math.round(a.progress * max));
            });
        }

        // Barra fixa embaixo: continuar depois ou confirmar que terminou.
        View bottomDivider = new View(this);
        bottomDivider.setBackgroundColor(pal.border);
        screen.addView(bottomDivider, lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setBackgroundColor(pal.surface);
        bottom.setPadding(dp(12), dp(10), dp(12), dp(12));
        if (a.read) {
            TextView back2 = pill("Voltar para Continuar lendo", pal.accent, pal.onAccent, 0);
            back2.setTextSize(15);
            back2.setOnClickListener(v -> backToContinuing(a));
            bottom.addView(back2, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        } else if (confirmFinish) {
            TextView cancel = pill("Ainda não terminei", pal.surface, pal.text, pal.border);
            cancel.setTextSize(15);
            cancel.setOnClickListener(v -> { confirmFinish = false; render(); });
            bottom.addView(cancel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView confirm = pill("Confirmar que terminei de ler", pal.accent, pal.onAccent, 0);
            confirm.setTextSize(15);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            cl.leftMargin = dp(8);
            confirm.setOnClickListener(v -> finishReading());
            bottom.addView(confirm, cl);
        } else {
            TextView later = pill("Continuar depois", pal.surface, pal.text, pal.border);
            later.setTextSize(15);
            later.setOnClickListener(v -> continueLater());
            bottom.addView(later, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView done = pill("Terminei de ler", pal.accent, pal.onAccent, 0);
            done.setTextSize(15);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            dl.leftMargin = dp(8);
            done.setOnClickListener(v -> { confirmFinish = true; render(); });
            bottom.addView(done, dl);
        }
        screen.addView(bottom, lpMatch());
        return screen;
    }

    private TextView barButton(String text, int color, Runnable action) {
        TextView b = tv(text, 17, color, true, false);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(dp(44));
        b.setPadding(dp(8), dp(10), dp(8), dp(10));
        b.setClickable(true);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void setFontScale(float scale) {
        float clamped = Math.max(0.85f, Math.min(1.5f, scale));
        prefs.edit().putFloat("font_scale", clamped).apply();
        render();
    }

    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { toast("Não consegui abrir o site."); }
    }

    private void fetchFullText(Engine.Article a) {
        if (busy) return;
        busy = true;
        render();
        io.execute(() -> {
            String text = "";
            String image = "";
            try {
                String[] fetched = Engine.fetchArticle(a.link);
                text = fetched[0];
                image = fetched[1];
            } catch (Exception ignored) {}
            String result = text;
            String foundImage = image;
            runOnUiThread(() -> {
                busy = false;
                if (!foundImage.isEmpty() && (a.image == null || a.image.isEmpty())) a.image = foundImage;
                if (!result.isEmpty()) { a.body = result; saveData(); }
                else if (!foundImage.isEmpty()) saveData();
                else toast("Não consegui buscar o texto completo. Você pode abrir no site.");
                render();
            });
        });
    }

    private void speakArticle(Engine.Article a) {
        String text = a.title + ". " +
            (a.body != null && !a.body.isEmpty() ? a.body : a.summary);
        if (tts == null) {
            tts = new TextToSpeech(this, status -> {
                if (status == TextToSpeech.SUCCESS) {
                    tts.setLanguage(new Locale("pt", "BR"));
                    speaking = true;
                    speakInChunks(text);
                    if (reading != null) render();
                } else toast("A voz não está disponível neste aparelho.");
            });
        } else {
            tts.setLanguage(new Locale("pt", "BR"));
            speaking = true;
            speakInChunks(text);
        }
    }

    /** Lê textos longos em partes (a voz do Android tem limite por chamada). */
    private void speakInChunks(String text) {
        int start = 0;
        boolean first = true;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + 3000);
            if (end < text.length()) {
                int cut = Math.max(text.lastIndexOf(". ", end), text.lastIndexOf("\n", end));
                if (cut > start + 500) end = cut + 1;
            }
            tts.speak(text.substring(start, end).trim(),
                first ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, null, "noticia");
            first = false;
            start = end;
        }
    }

    private void stopSpeech() {
        speaking = false;
        if (tts != null) tts.stop();
    }

    // ---------- Atualização ----------
    private void maybeAutoRefresh() {
        // Ao abrir/voltar e a cada 30 minutos com o aplicativo aberto, sem esperar.
        // A trava de 1 minuto só evita repetir a busca na mesma abertura.
        long now = System.currentTimeMillis();
        if (!sites.isEmpty() && !busy && now - lastAutoAttempt > 60_000L) {
            lastAutoAttempt = now;
            refreshAll(false);
        }
    }

    private void refreshAll(boolean announce) {
        if (busy || sites.isEmpty()) {
            if (announce && sites.isEmpty()) toast("Adicione um site primeiro.");
            return;
        }
        busy = true;
        if (announce) render();
        List<Engine.Site> snapshot = new ArrayList<>(sites);
        io.execute(() -> {
            List<Engine.Article> fresh = new ArrayList<>();
            int failed = 0;
            for (Engine.Site s : snapshot) {
                try {
                    fresh.addAll(Engine.refresh(s));
                    s.updatedAt = System.currentTimeMillis();
                } catch (Exception e) { failed++; }
            }
            int totalFailed = failed;
            runOnUiThread(() -> {
                busy = false;
                int added = fresh.isEmpty() ? 0 : mergeArticles(fresh);
                if (totalFailed < snapshot.size()) {
                    prefs.edit().putLong("last_refresh", System.currentTimeMillis()).apply();
                }
                saveData();
                // Atualização em segundo plano nunca interrompe a leitura:
                // com uma notícia aberta, nada é redesenhado nem fechado;
                // as notícias novas aparecem quando ele fechar a que está lendo.
                if (reading != null) return;
                if (announce) {
                    if (added > 0) toast(added + " notícias novas chegaram!");
                    else if (totalFailed == snapshot.size()) toast("Os sites não responderam agora. As notícias guardadas continuam aqui.");
                    else toast("Tudo atualizado. Nenhuma notícia nova por enquanto.");
                }
                render();
            });
        });
    }

    private void refreshSite(Engine.Site s) {
        if (busy) { toast("Já estou atualizando… só um instante."); return; }
        busy = true;
        showLoading("Atualizando " + s.name + "…");
        io.execute(() -> {
            try {
                List<Engine.Article> fresh = Engine.refresh(s);
                runOnUiThread(() -> {
                    busy = false; hideLoading();
                    int added = mergeArticles(fresh);
                    s.updatedAt = System.currentTimeMillis();
                    saveData();
                    toast(added > 0 ? added + " notícias novas do " + s.name + "!" :
                        s.name + " atualizado. Nenhuma notícia nova.");
                    render();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    busy = false; hideLoading();
                    toast("O " + s.name + " não respondeu agora.");
                });
            }
        });
    }

    // ---------- Notificações e atualização automática ----------
    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel("noticias") == null) {
                nm.createNotificationChannel(new NotificationChannel(
                    "noticias", "Notícias novas", NotificationManager.IMPORTANCE_DEFAULT));
            }
        }
    }

    static void scheduleAutoUpdate(Context context) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent intent = new Intent(context, UpdateReceiver.class);
        PendingIntent pi = PendingIntent.getBroadcast(context, 99, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP,
            System.currentTimeMillis() + 30 * 60_000L, AlarmManager.INTERVAL_HALF_HOUR, pi);
    }

    // ---------- OPML ----------
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == 41) importOpml(uri);
        if (requestCode == 42) exportOpml(uri);
    }

    private void importOpml(Uri uri) {
        showLoading("Adicionando sites…");
        io.execute(() -> {
            List<String> urls = new ArrayList<>();
            try (InputStream in = getContentResolver().openInputStream(uri);
                 BufferedReader reader = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("xmlUrl\\s*=\\s*\"([^\"]+)\"").matcher(sb.toString());
                while (m.find()) urls.add(Engine.decode(m.group(1)));
            } catch (Exception ignored) {}
            int addedSites = 0;
            for (String url : urls) {
                try {
                    Engine.Found found = Engine.discover(url);
                    final boolean[] added = {false};
                    runOnUiThread(() -> {
                        if (!alreadyAdded(found.site.name, found.site.pageUrl)) {
                            found.site.updatedAt = System.currentTimeMillis();
                            sites.add(found.site);
                            mergeArticles(found.articles);
                            added[0] = true;
                        }
                    });
                    Thread.sleep(80);
                    if (added[0]) addedSites++;
                } catch (Exception ignored) {}
            }
            int total = addedSites;
            runOnUiThread(() -> {
                hideLoading(); saveData(); render();
                toast(total > 0 ? total + " sites importados!" : "Nenhum site novo no arquivo.");
            });
        });
    }

    private void exportOpml(Uri uri) {
        io.execute(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n<head><title>Leitor de Notícias</title></head>\n<body>\n");
            for (Engine.Site s : sites) {
                String feed = s.feedUrl == null || s.feedUrl.isEmpty() ? s.pageUrl : s.feedUrl;
                sb.append("<outline text=\"").append(escapeXml(s.name))
                  .append("\" title=\"").append(escapeXml(s.name))
                  .append("\" type=\"rss\" xmlUrl=\"").append(escapeXml(feed))
                  .append("\" htmlUrl=\"").append(escapeXml(s.pageUrl)).append("\"/>\n");
            }
            sb.append("</body>\n</opml>\n");
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                out.write(sb.toString().getBytes("UTF-8"));
                runOnUiThread(() -> toast("Lista de sites salva!"));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Não consegui salvar o arquivo."));
            }
        });
    }

    private String escapeXml(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("\"", "&quot;")
            .replace("<", "&lt;").replace(">", "&gt;");
    }
}
