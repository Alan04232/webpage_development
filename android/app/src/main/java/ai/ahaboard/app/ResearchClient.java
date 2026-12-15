package ai.ahaboard.app;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** Only fixed public search endpoints. Never send API credentials or attachments. */
public final class ResearchClient {
    private static final Pattern CODE = Pattern.compile("(?i)\\b[A-Z]{2,6}[- ]?\\d{3}[A-Z]?\\b");
    private static final ExecutorService POOL = Executors.newFixedThreadPool(5);

    public static final class ResearchResult {
        public final List<String> sources = new ArrayList<>();
        public String contextText = "";
        public boolean hasData() { return !contextText.isEmpty(); }
        void add(String title, String url, String excerpt) {
            if (title.isEmpty() || !url.startsWith("https://")) return;
            sources.add(title + "\n" + url);
            contextText += "[" + sources.size() + "] " + title + " — " + excerpt + "\n";
        }
    }

    static String clean(String s) {
        return s.replaceAll("(?s)<[^>]{0,400}>", "").replace("&amp;", "&")
                .replace("&#038;", "&").replaceAll("\\s+", " ").trim();
    }

    static String topic(String query) {
        String s = query.trim().replaceAll("\\s+", " ").replaceFirst(
                "(?i)^(please )?(explain|teach me about|teach me|what is|what are|how does|tell me about|summarize) ", "")
                .replaceAll("(?i)\\b(ktu|pyqs?|previous year question papers?|notes)\\b", "")
                .replaceAll("[?!.]+$", "").trim();
        return s.substring(0, Math.min(100, s.length()));
    }

    private static String get(String address) throws Exception {
        HttpURLConnection c = (HttpURLConnection)new URL(address).openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(4500);
            c.setReadTimeout(5000);
            c.setRequestProperty("User-Agent", "AhaBoard/1.5 (https://github.com/Alan04232/webpage_development)");
            if (c.getResponseCode() != 200) return "";
            try (Reader in = new InputStreamReader(c.getInputStream(), "UTF-8")) {
                char[] block = new char[4096];
                StringBuilder text = new StringBuilder();
                int n;
                while ((n=in.read(block)) != -1) {
                    if (text.length()+n > 600000) return "";
                    text.append(block,0,n);
                }
                return text.toString();
            }
        } finally { c.disconnect(); }
    }

    private static List<String[]> papers(String id) throws Exception {
        String url = "https://ktuspecial.in/pyq/" + id.toLowerCase(Locale.ROOT) + "/";
        Matcher m = Pattern.compile("kpf-paper-name\">([A-Za-z]+ 20[0-9]{2})<").matcher(get(url));
        List<String> dates = new ArrayList<>();
        while (m.find() && dates.size()<16) dates.add(m.group(1));
        if (dates.isEmpty()) return Collections.emptyList();
        return Collections.singletonList(new String[]{"KTU Special · " + id + " · " +
                android.text.TextUtils.join(", ", dates), url, "Exam dates only. No question text retrieved."});
    }

    private static List<String[]> notes(String query) throws Exception {
        JSONArray hits = new JSONArray(get("https://ktunotes.in/wp-json/wp/v2/search?search=" +
                query + "&per_page=10&_fields=title,url"));
        List<String[]> list = new ArrayList<>();
        for (int i=0; i<hits.length() && list.size()<4; i++) {
            JSONObject row = hits.getJSONObject(i);
            String link = row.optString("url");
            String name = clean(row.optString("title"));
            if (link.startsWith("https://ktunotes.in/") && name.matches("(?i).*(notes|question paper).*"))
                list.add(new String[]{"KTU Notes · "+name, link, "Resource title only."});
        }
        return list;
    }

    private static List<String[]> wiki(String q) throws Exception {
        String url = "https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrnamespace=0&gsrlimit=1&prop=extracts&exintro=1&explaintext=1&exchars=1000&format=json&formatversion=2&gsrsearch="+q;
        JSONObject page = new JSONObject(get(url)).getJSONObject("query").getJSONArray("pages").getJSONObject(0);
        return Collections.singletonList(new String[]{"Wikipedia · "+page.getString("title"),
                "https://en.wikipedia.org/?curid="+page.getInt("pageid"), page.optString("extract")});
    }

    private static List<String[]> journal(String q, String prefix, String label) throws Exception {
        String url = "https://api.crossref.org/works?filter=prefix:"+prefix+
                "&query.title="+q+"&rows=1&select=title,DOI,abstract";
        JSONObject item = new JSONObject(get(url)).getJSONObject("message").getJSONArray("items").getJSONObject(0);
        String doi = item.getString("DOI");
        if (!doi.startsWith(prefix+"/")) return Collections.emptyList();
        String summary = clean(item.optString("abstract", "Bibliographic record only."));
        return Collections.singletonList(new String[]{label+" · "+clean(item.getJSONArray("title").getString(0)),
                "https://doi.org/"+doi, summary.substring(0, Math.min(750,summary.length()))});
    }

    public static ResearchResult gather(String query) {
        return gather(query, false);
    }

    public static ResearchResult gather(String query, boolean includeNotes) {
        ResearchResult result = new ResearchResult();
        Matcher match = CODE.matcher(query);
        String id = match.find() ? match.group().replaceAll("[- ]","").toUpperCase(Locale.ROOT) : "";
        String subject = topic(query);
        if (subject.length()<2 && id.isEmpty()) return result;
        try {
            String q = URLEncoder.encode(subject,"UTF-8");
            List<Callable<List<String[]>>> tasks = new ArrayList<>();
            if (!id.isEmpty()) tasks.add(() -> papers(id));
            if (includeNotes || !id.isEmpty() || query.matches("(?is).*\\b(ktu|pyqs?)\\b.*"))
                tasks.add(() -> notes(id.isEmpty()?q:id));
            String academic = CODE.matcher(subject).replaceAll("").trim();
            if (academic.length()>=3) {
                String title = URLEncoder.encode(academic,"UTF-8");
                tasks.add(() -> wiki(title));
                tasks.add(() -> journal(title,"10.1109","IEEE via Crossref"));
                tasks.add(() -> journal(title,"10.1038","Nature Portfolio via Crossref"));
            }
            for (Future<List<String[]>> job : POOL.invokeAll(tasks, 7, TimeUnit.SECONDS)) {
                try {
                    for (String[] row : job.get()) result.add(row[0], row[1], row[2]);
                } catch (ExecutionException | CancellationException unavailable) {
                    // One unavailable provider should not discard other results.
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
        return result;
    }
}
