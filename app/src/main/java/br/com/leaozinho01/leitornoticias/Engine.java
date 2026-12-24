package br.com.leaozinho01.leitornoticias;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import org.json.JSONArray;
import org.json.JSONObject;

/** Motor de leitura: encontra feed RSS/Atom ou lê as manchetes da página. Sem bibliotecas externas. */
public final class Engine {
    private Engine() {}

    public static final class Site {
        public String name, pageUrl, feedUrl, category;
        public boolean scrape;
        public boolean wordpress;
        public long updatedAt;
        public Site(String n, String p, String f, boolean s) { name=n; pageUrl=p; feedUrl=f; scrape=s; category=""; }
    }

    public static final class Article {
        public String site, title, link, summary, date, image, body;
        public boolean favorite, read, saved;
        public boolean started;      // começou a ler e ainda não confirmou que terminou
        public double progress;      // 0 a 1: ponto onde parou na leitura
        public long openedAt;        // última abertura (ordena o Continuar lendo)
        public Article(String s,String t,String l,String sum,String d){site=s;title=t;link=l;summary=sum;date=d;image="";body="";}
    }

    public static final class Found {
        public Site site; public List<Article> articles = new ArrayList<>();
    }

    private static String fetch(String url) throws Exception { return fetch(url, 3_000_000); }

    private static String fetch(String url, int maxBytes) throws Exception {
        String current = url;
        for (int redirect = 0; redirect < 6; redirect++) {
            HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            c.setConnectTimeout(15000); c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) LeitorDeNoticias/3.3");
        c.setRequestProperty("Accept", "text/html,application/json,application/rss+xml,application/atom+xml,application/xml;q=0.9,*/*;q=0.8");
        c.setRequestProperty("Accept-Encoding", "gzip");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String location = c.getHeaderField("Location");
                c.disconnect();
                if (location == null || location.isEmpty()) throw new Exception("HTTP " + code);
                current = new URL(new URL(current), location).toString();
                continue;
            }
            if (code >= 400) throw new Exception("HTTP " + code);
        InputStream in = c.getInputStream();
        if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n, total = 0;
        while ((n = in.read(buf)) > 0 && total < maxBytes) { bos.write(buf, 0, n); total += n; }
        in.close();
        String ct = c.getContentType() == null ? "" : c.getContentType().toLowerCase();
        String charset = "UTF-8";
        Matcher m = Pattern.compile("charset=([\\w\\-]+)").matcher(ct);
        if (m.find()) charset = m.group(1);
        String text;
        try { text = new String(bos.toByteArray(), Charset.forName(charset)); }
        catch (Exception e) { text = new String(bos.toByteArray(), "UTF-8"); }
        if (charset.equalsIgnoreCase("UTF-8")) {
            Matcher mm = Pattern.compile("(?i)charset=[\"']?([\\w\\-]+)").matcher(text.substring(0, Math.min(2000, text.length())));
            if (mm.find() && !mm.group(1).equalsIgnoreCase("utf-8")) {
                try { text = new String(bos.toByteArray(), Charset.forName(mm.group(1))); } catch (Exception ignored) {}
            }
        }
            return text;
        }
        throw new Exception("Redirecionamentos demais");
    }

    public static String normalizeUrl(String raw) {
        String u = raw == null ? "" : raw.trim();
        if (u.isEmpty()) return u;
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
        return u;
    }

    public static String domainOf(String url) {
        try { String h = new URL(url).getHost(); return h.startsWith("www.") ? h.substring(4) : h; }
        catch (Exception e) { return url; }
    }

    private static boolean looksLikeFeed(String text) {
        String head = text.substring(0, Math.min(3000, text.length())).toLowerCase();
        return head.contains("<rss") || head.contains("<feed") || head.contains("<rdf");
    }

    /** Procura o site: tenta feed direto, link alternate na página, caminhos comuns e por fim lê a página. */
    public static Found discover(String rawUrl) throws Exception {
        String url = normalizeUrl(rawUrl);
        String text = fetch(url);
        Found found = new Found();
        if (looksLikeFeed(text)) {
            String name = tag(text, "title");
            found.site = new Site(name.isEmpty() ? domainOf(url) : clean(name), url, url, false);
            found.articles = parseFeed(text, found.site.name);
            enrichImages(found.articles, 20);
            return found;
        }
        String siteName = pageTitle(text);
        if (siteName.isEmpty()) siteName = domainOf(url);
        String feedUrl = alternateFeed(text, url);
        if (feedUrl == null) {
            for (String path : new String[]{"/feed/", "/feed", "/rss", "/rss.xml", "/atom.xml", "/index.xml"}) {
                try {
                    String candidate = new URL(new URL(url), path).toString();
                    String ft = fetch(candidate);
                    if (looksLikeFeed(ft)) { feedUrl = candidate; text = ft; break; }
                } catch (Exception ignored) {}
            }
        }
        if (feedUrl != null) {
            try {
                if (!looksLikeFeed(text)) text = fetch(feedUrl);
                found.site = new Site(siteName, url, feedUrl, false);
                found.articles = parseFeed(text, siteName);
                if (!found.articles.isEmpty()) { enrichImages(found.articles, 20); return found; }
            } catch (Exception ignored) { /* feed quebrado: tenta direto do site abaixo */ }
        }
        // Sem feed (ou feed vazio/quebrado): puxa todas as notícias direto do site.
        // WordPress: API do próprio site, até 500 mais recentes, com foto/resumo/horário real.
        found.site = new Site(siteName, url, "", true);
        try {
            found.articles = wordpressArticles(url, siteName, 500);
            if (!found.articles.isEmpty()) {
                found.site.wordpress = true;
                enrichImages(found.articles, 12);
                return found;
            }
        } catch (Exception ignored) { /* não é WordPress ou a API está bloqueada */ }
        found.articles = scrapeSite(text, url, siteName, 10);
        if (found.articles.isEmpty()) throw new Exception("Não encontrei notícias nesse endereço.");
        enrichImages(found.articles, 20);
        return found;
    }

    /** Atualização de rotina: traz as mais recentes (a mescla preserva as antigas guardadas). */
    public static List<Article> refresh(Site site) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                List<Article> articles;
                if (!site.scrape && site.feedUrl != null && !site.feedUrl.isEmpty()) {
                    articles = parseFeed(fetch(site.feedUrl), site.name);
                    if (articles.isEmpty()) throw new Exception("Feed vazio");
                } else {
                    // Site sem feed: direto do site. WordPress primeiro (horário real,
                    // foto e resumo); se falhar, lê as páginas do próprio site.
                    try {
                        articles = wordpressArticles(site.pageUrl, site.name, 100);
                        if (articles.isEmpty()) throw new Exception("API vazia");
                        site.wordpress = true;
                    } catch (Exception wpError) {
                        articles = scrapeSite(fetch(site.pageUrl), site.pageUrl, site.name, 3);
                        if (articles.isEmpty()) throw wpError;
                    }
                }
                enrichImages(articles, 12);
                return articles;
            } catch (Exception e) {
                last = e;
                if (attempt == 0) Thread.sleep(1200);
            }
        }
        throw last;
    }

    /**
     * Notícias direto da API WordPress do próprio site (?rest_route=/wp/v2/posts),
     * que funciona mesmo quando /feed/ e /wp-json/ estão bloqueados.
     * Páginas de 100 buscadas em paralelo, até o limite pedido.
     */
    public static List<Article> wordpressArticles(String pageUrl, String siteName, int max) throws Exception {
        URL base = new URL(normalizeUrl(pageUrl));
        String root = base.getProtocol() + "://" + base.getHost() +
            (base.getPort() > 0 ? ":" + base.getPort() : "") + "/";
        int pages = Math.max(1, (max + 99) / 100);
        final List<List<Article>> byPage = new ArrayList<>();
        for (int i = 0; i < pages; i++) byPage.add(null);
        final Exception[] failure = new Exception[1];
        List<Thread> threads = new ArrayList<>();
        for (int page = 1; page <= pages; page++) {
            final int p = page;
            Thread t = new Thread(() -> {
                try {
                    String api = root + "?rest_route=/wp/v2/posts&per_page=100&page=" + p +
                        "&_fields=date,date_gmt,link,title,excerpt,_links,_embedded" +
                        "&_embed=wp:featuredmedia";
                    byPage.set(p - 1, parseWordpress(fetch(api, 4_000_000), siteName));
                } catch (Exception e) {
                    synchronized (failure) { if (failure[0] == null) failure[0] = e; }
                }
            });
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) t.join(60_000);
        Map<String, Article> map = new LinkedHashMap<>();
        for (List<Article> list : byPage) {
            if (list == null) continue;
            for (Article a : list) if (!map.containsKey(a.link)) map.put(a.link, a);
        }
        if (map.isEmpty() && failure[0] != null) throw failure[0];
        List<Article> out = new ArrayList<>(map.values());
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    static List<Article> parseWordpress(String json, String siteName) throws Exception {
        List<Article> out = new ArrayList<>();
        JSONArray posts = new JSONArray(json.trim());
        for (int i = 0; i < posts.length(); i++) {
            JSONObject post = posts.optJSONObject(i);
            if (post == null) continue;
            String title = clean(post.optJSONObject("title") == null ? "" :
                post.optJSONObject("title").optString("rendered"));
            String link = decode(post.optString("link")).trim();
            if (title.isEmpty() || !link.startsWith("http")) continue;
            String summary = clean(post.optJSONObject("excerpt") == null ? "" :
                post.optJSONObject("excerpt").optString("rendered"));
            summary = summary.replaceAll("\\s*\\[\u2026\\]\\s*$", "").replaceAll("\\s*\u2026\\s*$", "").trim();
            if (summary.length() > 400) summary = summary.substring(0, 400).trim() + "…";
            String gmt = post.optString("date_gmt").trim();
            String date = !gmt.isEmpty() && !"0000-00-00T00:00:00".equals(gmt)
                ? gmt + "Z" : post.optString("date").trim();
            Article a = new Article(siteName, title, link, summary, date);
            a.image = wordpressImage(post, link);
            out.add(a);
        }
        return out;
    }

    private static String wordpressImage(JSONObject post, String link) {
        try {
            JSONObject embedded = post.optJSONObject("_embedded");
            JSONArray media = embedded == null ? null : embedded.optJSONArray("wp:featuredmedia");
            if (media == null || media.length() == 0) return "";
            JSONObject first = media.optJSONObject(0);
            if (first == null) return "";
            JSONObject details = first.optJSONObject("media_details");
            JSONObject sizes = details == null ? null : details.optJSONObject("sizes");
            for (String size : new String[]{"medium_large", "large", "medium", "full"}) {
                JSONObject s = sizes == null ? null : sizes.optJSONObject(size);
                if (s != null) {
                    String image = resolveImage(link, s.optString("source_url"));
                    if (!image.isEmpty()) return image;
                }
            }
            return resolveImage(link, first.optString("source_url"));
        } catch (Exception e) {
            return "";
        }
    }

    /** Lê as manchetes do próprio site seguindo a paginação ("próxima página"). */
    public static List<Article> scrapeSite(String firstHtml, String base, String siteName,
                                           int maxPages) throws Exception {
        Map<String, Article> map = new LinkedHashMap<>();
        String html = firstHtml;
        String url = base;
        java.util.Set<String> visited = new java.util.HashSet<>();
        for (int page = 0; page < maxPages && html != null; page++) {
            visited.add(url);
            for (Article a : scrapePage(html, url, siteName)) {
                if (!map.containsKey(a.link)) map.put(a.link, a);
            }
            if (map.size() >= 500) break;
            String next = nextPageUrl(html, url);
            if (next == null || visited.contains(next)) break;
            url = next;
            try { html = fetch(url); } catch (Exception e) { break; }
        }
        return new ArrayList<>(map.values());
    }

    private static String nextPageUrl(String html, String base) {
        Matcher links = Pattern.compile("(?is)<a\s([^>]*)>(.*?)</a>").matcher(html);
        String fallback = null;
        while (links.find()) {
            String attrs = links.group(1);
            String rel = attr(attrs, "rel").toLowerCase();
            String text = clean(links.group(2)).toLowerCase();
            String href = attr(attrs, "href");
            if (href.isEmpty()) continue;
            boolean isNext = rel.contains("next") || text.equals("próxima") ||
                text.equals("proxima") || text.startsWith("próxima página") ||
                text.startsWith("proxima pagina") || text.equals("next") || text.equals("»");
            if (!isNext) continue;
            try {
                String abs = new URL(new URL(base), decode(href)).toString();
                if (rel.contains("next")) return abs;
                if (fallback == null) fallback = abs;
            } catch (Exception ignored) {}
        }
        Matcher linkTags = Pattern.compile("(?is)<link\s([^>]*)>").matcher(html);
        while (linkTags.find()) {
            String attrs = linkTags.group(1);
            if (attr(attrs, "rel").toLowerCase().contains("next")) {
                try { return new URL(new URL(base), decode(attr(attrs, "href"))).toString(); }
                catch (Exception ignored) {}
            }
        }
        return fallback;
    }

    /** Milissegundos da data da notícia (feed, WordPress ou ISO), ou 0 se não der para ler. */
    public static long dateMillis(String raw) {
        if (raw == null || raw.trim().isEmpty()) return 0;
        String value = raw.trim();
        String[][] patterns = {
            {"EEE, dd MMM yyyy HH:mm:ss Z", "US"},
            {"EEE, dd MMM yyyy HH:mm:ss zzz", "US"},
            {"EEE, dd MMM yyyy HH:mm Z", "US"},
            {"yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "US"},
            {"yyyy-MM-dd'T'HH:mm:ssXXX", "US"},
            {"yyyy-MM-dd'T'HH:mmXXX", "US"},
            {"yyyy-MM-dd'T'HH:mm:ss'Z'", "UTC"},
            {"yyyy-MM-dd'T'HH:mm:ss", "BR"},
            {"yyyy-MM-dd HH:mm:ss", "BR"},
            {"yyyy-MM-dd", "BR"},
        };
        for (String[] p : patterns) {
            try {
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(p[0], java.util.Locale.US);
                f.setLenient(false);
                if (p[1].equals("UTC")) f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                if (p[1].equals("BR")) f.setTimeZone(java.util.TimeZone.getTimeZone("America/Sao_Paulo"));
                java.util.Date d = f.parse(value);
                if (d != null) return d.getTime();
            } catch (Exception ignored) {}
        }
        return 0;
    }

    /** Ordem de todas as listas: não lidas em cima, já lidas no fim da fila;
     *  dentro de cada grupo, da mais nova para a mais antiga. */
    public static void sortArticles(List<Article> list) {
        java.util.Collections.sort(list, (a, b) -> {
            if (a.read != b.read) return a.read ? 1 : -1;
            long da = dateMillis(a.date), db = dateMillis(b.date);
            if (da != db) return da > db ? -1 : 1;
            return a.title.compareToIgnoreCase(b.title);
        });
    }

    /** Completa imagens ausentes buscando a imagem principal da página da notícia. */
    public static void enrichImages(List<Article> articles, int maxLookups) {
        int lookups = 0;
        for (Article a : articles) {
            if (lookups >= maxLookups) break;
            if (a.image != null && !a.image.isEmpty()) continue;
            lookups++;
            try {
                String image = articleImage(a.link);
                if (!image.isEmpty()) a.image = image;
            } catch (Exception ignored) {}
        }
    }

    /** Imagem principal (og:image/twitter:image/JSON-LD/primeira imagem grande) da página. */
    public static String articleImage(String url) throws Exception {
        return imageFromHtml(fetch(url), url);
    }

    private static String alternateFeed(String html, String base) {
        Matcher m = Pattern.compile("(?is)<link[^>]+>").matcher(html);
        while (m.find()) {
            String tag = m.group().toLowerCase();
            if (tag.contains("alternate") && (tag.contains("rss") || tag.contains("atom") || tag.contains("xml"))) {
                Matcher h = Pattern.compile("(?i)href\\s*=\\s*[\"']([^\"']+)[\"']").matcher(m.group());
                if (h.find()) {
                    try { return new URL(new URL(base), decode(h.group(1))).toString(); } catch (Exception ignored) {}
                }
            }
        }
        return null;
    }

    private static String pageTitle(String html) {
        Matcher m = Pattern.compile("(?is)<meta[^>]+property\\s*=\\s*[\"']og:site_name[\"'][^>]*content\\s*=\\s*[\"']([^\"']+)[\"']").matcher(html);
        if (m.find()) return clean(m.group(1));
        String t = clean(tag(html, "title"));
        t = t.replaceAll("\\s*[|\\-–—]\\s*[^|\\-–—]{0,40}$", "").trim();
        return t;
    }

    public static List<Article> parseFeed(String xml, String siteName) {
        List<Article> out = new ArrayList<>();
        Matcher items = Pattern.compile("(?is)<(item|entry)[\\s>].*?</\\1>").matcher(xml);
        while (items.find() && out.size() < 200) {
            String block = items.group();
            String title = clean(tag(block, "title"));
            String link = clean(tag(block, "link"));
            if (link.isEmpty()) {
                Matcher lm = Pattern.compile("(?is)<link[^>]+href\\s*=\\s*[\"']([^\"']+)[\"']").matcher(block);
                if (lm.find()) link = decode(lm.group(1));
            }
            if (link.isEmpty()) {
                String guid = clean(tag(block, "guid"));
                if (guid.startsWith("http")) link = guid;
            }
            if (title.isEmpty() || !link.startsWith("http")) continue;
            String summary = clean(tag(block, "description"));
            if (summary.isEmpty()) summary = clean(tag(block, "summary"));
            if (summary.isEmpty()) summary = clean(tag(block, "content:encoded"));
            if (summary.length() > 400) summary = summary.substring(0, 400).trim() + "…";
            String date = clean(tag(block, "pubDate"));
            if (date.isEmpty()) date = clean(tag(block, "published"));
            if (date.isEmpty()) date = clean(tag(block, "updated"));
            if (date.isEmpty()) date = clean(tag(block, "dc:date"));
            Article a = new Article(siteName, title, link, summary, date);
            a.image = feedImage(block, link);
            out.add(a);
        }
        return out;
    }

    private static String feedImage(String block, String base) {
        String best = "";
        int bestScore = -1;
        Matcher tags = Pattern.compile("(?is)<([a-z0-9:_\\-]+)([^>]*)>").matcher(block);
        while (tags.find()) {
            String name = tags.group(1).toLowerCase();
            String attrs = tags.group(2);
            boolean mediaTag = name.equals("media:content") || name.equals("media:thumbnail") ||
                name.equals("enclosure") || name.equals("itunes:image") || name.equals("image") ||
                name.equals("media:group");
            if (!mediaTag) continue;
            String type = attr(attrs, "type").toLowerCase();
            String medium = attr(attrs, "medium").toLowerCase();
            if ((!type.isEmpty() && !type.startsWith("image")) ||
                (!medium.isEmpty() && !medium.equals("image"))) continue;
            String raw = firstNonEmpty(attr(attrs, "url"), attr(attrs, "href"), attr(attrs, "src"));
            String image = resolveImage(base, raw);
            if (image.isEmpty()) continue;
            int score = 100 + intAttr(attrs, "width") / 10 + intAttr(attrs, "height") / 20;
            if (name.equals("media:thumbnail")) score += 20;
            if (score > bestScore) { bestScore = score; best = image; }
        }
        if (!best.isEmpty()) return best;
        return imageFromHtml(block, base);
    }

    /** Extrai a melhor imagem de um trecho HTML/XML, resolvendo endereços relativos. */
    public static String imageFromHtml(String html, String base) {
        if (html == null || html.isEmpty()) return "";

        // Metadados sociais são a imagem escolhida pelo próprio site para a notícia.
        Matcher metas = Pattern.compile("(?is)<meta\\b([^>]*)>").matcher(html);
        while (metas.find()) {
            String attrs = metas.group(1);
            String key = firstNonEmpty(attr(attrs, "property"), attr(attrs, "name"), attr(attrs, "itemprop"))
                .toLowerCase();
            if (key.equals("og:image") || key.equals("og:image:url") || key.equals("og:image:secure_url") ||
                key.equals("twitter:image") || key.equals("twitter:image:src") || key.equals("image")) {
                String image = resolveImage(base, attr(attrs, "content"));
                if (!image.isEmpty()) return image;
            }
        }
        Matcher links = Pattern.compile("(?is)<link\\b([^>]*)>").matcher(html);
        while (links.find()) {
            String attrs = links.group(1);
            if (attr(attrs, "rel").toLowerCase().contains("image_src")) {
                String image = resolveImage(base, attr(attrs, "href"));
                if (!image.isEmpty()) return image;
            }
        }
        // JSON-LD: "image":"...", "image":["..."] ou "image":{"url":"..."}
        Matcher json = Pattern.compile("(?is)\"image\"\\s*:\\s*(?:\\[\\s*)?(?:\\{[^}]*?\"url\"\\s*:\\s*)?\"([^\"]+)\"")
            .matcher(html);
        while (json.find()) {
            String image = resolveImage(base, json.group(1).replace("\\/", "/"));
            if (!image.isEmpty()) return image;
        }

        String best = "";
        int bestScore = -1;
        Matcher imgs = Pattern.compile("(?is)<(img|source)\\b([^>]*)>").matcher(html);
        while (imgs.find()) {
            String attrs = imgs.group(2);
            String raw = firstNonEmpty(srcsetBest(attr(attrs, "srcset")),
                srcsetBest(attr(attrs, "data-srcset")), attr(attrs, "data-src"),
                attr(attrs, "data-lazy-src"), attr(attrs, "data-original"), attr(attrs, "src"));
            String image = resolveImage(base, raw);
            if (image.isEmpty()) continue;
            int width = intAttr(attrs, "width");
            int height = intAttr(attrs, "height");
            if ((width > 0 && width < 160) || (height > 0 && height < 90)) continue;
            String hint = (attr(attrs, "class") + " " + attr(attrs, "id") + " " + attr(attrs, "alt"))
                .toLowerCase();
            int score = Math.min(width, 1600) / 8 + Math.min(height, 1200) / 16;
            if (hint.contains("hero") || hint.contains("featured") || hint.contains("article") ||
                hint.contains("main") || hint.contains("capa") || hint.contains("destaque")) score += 120;
            if (score > bestScore) { bestScore = score; best = image; }
        }
        if (!best.isEmpty()) return best;

        Matcher bg = Pattern.compile("(?is)background(?:-image)?\\s*:\\s*url\\(\\s*[\"']?([^\"')]+)")
            .matcher(html);
        while (bg.find()) {
            String image = resolveImage(base, bg.group(1));
            if (!image.isEmpty()) return image;
        }
        return "";
    }

    public static String resolveImage(String base, String raw) {
        if (raw == null) return "";
        String value = decode(raw).trim();
        if (value.isEmpty() || value.startsWith("data:") || value.startsWith("blob:")) return "";
        if (value.startsWith("//")) value = "https:" + value;
        try {
            String absolute = new URL(new URL(base), value).toString();
            String lower = absolute.toLowerCase();
            String path = lower.split("[?#]")[0];
            if (path.endsWith(".svg") || lower.contains("spacer") || lower.contains("tracking") ||
                lower.contains("pixel.gif") || lower.contains("/logo") || lower.contains("logo.") ||
                lower.contains("/icon") || lower.contains("favicon") || lower.contains("/avatar") ||
                lower.contains("sprite")) return "";
            return absolute;
        } catch (Exception e) {
            return "";
        }
    }

    private static String attr(String attrs, String name) {
        Matcher m = Pattern.compile("(?is)(?:^|\\s)" + Pattern.quote(name) +
            "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))").matcher(attrs == null ? "" : attrs);
        if (!m.find()) return "";
        for (int i = 1; i <= 3; i++) if (m.group(i) != null) return decode(m.group(i)).trim();
        return "";
    }

    private static int intAttr(String attrs, String name) {
        try { return Integer.parseInt(attr(attrs, name).replaceAll("[^0-9]", "")); }
        catch (Exception e) { return 0; }
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) if (value != null && !value.trim().isEmpty()) return value.trim();
        return "";
    }

    private static String srcsetBest(String srcset) {
        if (srcset == null || srcset.trim().isEmpty()) return "";
        String best = "";
        double bestSize = -1;
        Matcher m = Pattern.compile("(?is)(\\S+)\\s*(\\d+(?:\\.\\d+)?)?[wx]?\\s*(?:,|$)").matcher(srcset.trim());
        while (m.find()) {
            String url = m.group(1).replaceAll(",$", "");
            double size = 1;
            try { if (m.group(2) != null) size = Double.parseDouble(m.group(2)); } catch (Exception ignored) {}
            if (size > bestSize) { bestSize = size; best = url; }
        }
        return best;
    }

    /** Imagem mais próxima do título em páginas sem feed (cartão da notícia). */
    private static String nearbyImage(String html, int start, int end, String base, java.util.Set<String> used) {
        String best = "";
        double bestScore = -1;
        Matcher imgs = Pattern.compile("(?is)<(img|source)\\b([^>]*)>").matcher(html);
        while (imgs.find()) {
            int distance = imgs.start() > end ? imgs.start() - end :
                (imgs.end() < start ? start - imgs.end() : 0);
            if (distance > 3500) continue;
            String attrs = imgs.group(2);
            String raw = firstNonEmpty(srcsetBest(attr(attrs, "srcset")),
                srcsetBest(attr(attrs, "data-srcset")), attr(attrs, "data-src"),
                attr(attrs, "data-lazy-src"), attr(attrs, "data-original"), attr(attrs, "src"));
            String image = resolveImage(base, raw);
            if (image.isEmpty() || used.contains(image)) continue;
            int width = intAttr(attrs, "width");
            int height = intAttr(attrs, "height");
            if ((width > 0 && width < 160) || (height > 0 && height < 90)) continue;
            double score = 4000 - distance + Math.min(width, 1200) / 10.0;
            if (score > bestScore) { bestScore = score; best = image; }
        }
        if (!best.isEmpty()) used.add(best);
        return best;
    }

    /** Lê manchetes direto da página inicial (sites sem feed, como o maisfe.org). */
    public static List<Article> scrapePage(String html, String base, String siteName) {
        Map<String, Article> map = new LinkedHashMap<>();
        java.util.Set<String> usedImages = new java.util.HashSet<>();
        String host = domainOf(base);
        Matcher m = Pattern.compile("(?is)<a\\s[^>]*href\\s*=\\s*[\"']([^\"'#]+)[\"'][^>]*>(.*?)</a>").matcher(html);
        while (m.find() && map.size() < 60) {
            String href = decode(m.group(1).trim());
            String inner = m.group(2);
            String title = clean(inner);
            if (title.length() < 25 || title.length() > 220) continue;
            String low = title.toLowerCase();
            if (low.contains("leia mais") || low.contains("saiba mais") || low.equals("início")) continue;
            String abs;
            try { abs = new URL(new URL(base), href).toString(); } catch (Exception e) { continue; }
            if (!domainOf(abs).endsWith(host) && !host.endsWith(domainOf(abs))) continue;
            if (abs.equals(base) || abs.endsWith("/")) {
                String path = abs.replaceFirst("https?://[^/]+", "");
                if (path.length() < 8) continue;
            }
            if (map.containsKey(abs)) continue;
            Article a = new Article(siteName, title, abs, "", "");
            a.image = imageFromHtml(inner, base);
            if (a.image.isEmpty()) a.image = nearbyImage(html, m.start(), m.end(), base, usedImages);
            else usedImages.add(a.image);
            map.put(abs, a);
        }
        return new ArrayList<>(map.values());
    }

    /** Texto completo da página da notícia: só os parágrafos, sem menu e rodapé. */
    public static String fullText(String url) throws Exception {
        return fetchArticle(url)[0];
    }

    /** Retorna {texto completo, imagem principal} buscando a página uma única vez. */
    public static String[] fetchArticle(String url) throws Exception {
        String html = fetch(url);
        String image = imageFromHtml(html, url);
        html = html.replaceAll("(?is)<(script|style|header|footer|nav|aside|form|noscript|svg)[\\s>].*?</\\1>", " ");
        StringBuilder sb = new StringBuilder();
        Matcher m = Pattern.compile("(?is)<p[\\s>](.*?)</p>").matcher(html);
        while (m.find()) {
            String p = clean(m.group(1));
            if (p.length() >= 60 && !sb.toString().contains(p)) {
                if (sb.length() > 0) sb.append("\n\n");
                sb.append(p);
                if (sb.length() > 20000) break;
            }
        }
        return new String[]{sb.toString(), image};
    }

    public static String localSummary(Article a) {
        String text = (a.body != null && a.body.length() > 200) ? a.body : a.summary;
        if (text == null || text.trim().isEmpty()) text = a.title;
        String[] sentences = text.replace("\n", " ").split("(?<=[.!?])\\s+");
        StringBuilder sb = new StringBuilder();
        for (String s : sentences) {
            if (s.trim().length() < 20) continue;
            if (sb.length() > 0) sb.append(" ");
            sb.append(s.trim());
            if (sb.length() > 420) break;
        }
        return sb.length() == 0 ? text.trim() : sb.toString();
    }

    private static String tag(String xml, String name) {
        Matcher m = Pattern.compile("(?is)<" + Pattern.quote(name) + "(?:\\s[^>]*)?>(.*?)</" + Pattern.quote(name) + ">").matcher(xml);
        if (!m.find()) return "";
        String v = m.group(1).trim();
        if (v.startsWith("<![CDATA[") && v.endsWith("]]>")) v = v.substring(9, v.length() - 3);
        return v;
    }

    public static String clean(String html) {
        if (html == null) return "";
        String t = html.replaceAll("(?is)<br\\s*/?>", " ")
                       .replaceAll("(?is)</p>", " ")
                       .replaceAll("(?is)<[^>]+>", " ");
        t = decode(t);
        return t.replaceAll("\\s+", " ").trim();
    }

    private static final Map<String, String> ENTITIES = new LinkedHashMap<>();
    static {
        String[][] e = {{"amp","&"},{"lt","<"},{"gt",">"},{"quot","\""},{"apos","'"},{"nbsp"," "},
            {"ccedil","ç"},{"Ccedil","Ç"},{"atilde","ã"},{"Atilde","Ã"},{"otilde","õ"},{"Otilde","Õ"},
            {"aacute","á"},{"eacute","é"},{"iacute","í"},{"oacute","ó"},{"uacute","ú"},
            {"Aacute","Á"},{"Eacute","É"},{"Iacute","Í"},{"Oacute","Ó"},{"Uacute","Ú"},
            {"agrave","à"},{"egrave","è"},{"acirc","â"},{"ecirc","ê"},{"icirc","î"},{"ocirc","ô"},{"ucirc","û"},
            {"Acirc","Â"},{"Ecirc","Ê"},{"Ocirc","Ô"},{"auml","ä"},{"ouml","ö"},{"uuml","ü"},
            {"hellip","…"},{"mdash","—"},{"ndash","–"},{"lsquo","‘"},{"rsquo","’"},
            {"ldquo","“"},{"rdquo","”"},{"laquo","«"},{"raquo","»"},{"middot","·"},{"bull","•"},
            {"copy","©"},{"reg","®"},{"deg","°"},{"ordm","º"},{"ordf","ª"}};
        for (String[] p : e) ENTITIES.put(p[0], p[1]);
    }

    /** Decodifica entidades nomeadas, numéricas e duplamente codificadas (&amp;ccedil;). */
    public static String decode(String s) {
        if (s == null) return "";
        String out = s;
        for (int pass = 0; pass < 3; pass++) {
            String before = out;
            Matcher num = Pattern.compile("&#(x[0-9a-fA-F]+|\\d+);").matcher(out);
            StringBuffer sb = new StringBuffer();
            while (num.find()) {
                try {
                    String g = num.group(1);
                    int cp = g.startsWith("x") ? Integer.parseInt(g.substring(1), 16) : Integer.parseInt(g);
                    num.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
                } catch (Exception ex) { num.appendReplacement(sb, ""); }
            }
            num.appendTail(sb);
            out = sb.toString();
            for (Map.Entry<String, String> e : ENTITIES.entrySet()) {
                out = out.replace("&" + e.getKey() + ";", e.getValue());
            }
            if (out.equals(before)) break;
        }
        return out;
    }
}
