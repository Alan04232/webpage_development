package ai.ahaboard.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Gathers verified reference snippets from Wikipedia and DuckDuckGo Instant Answer API
 * so the tutor does not rely solely on model weights.
 */
public final class ResearchClient {

    public static final class ResearchResult {
        public final String contextText;
        public final List<String> sources;

        public ResearchResult(String contextText, List<String> sources) {
            this.contextText = contextText;
            this.sources = sources;
        }

        public boolean hasData() {
            return contextText != null && !contextText.trim().isEmpty();
        }
    }

    public static ResearchResult gather(String query) {
        String clean = cleanQuery(query);
        if (clean.isEmpty()) {
            return new ResearchResult("", new ArrayList<>());
        }

        StringBuilder context = new StringBuilder();
        List<String> sources = new ArrayList<>();

        // 1. Wikipedia search + summary
        try {
            String encoded = URLEncoder.encode(clean, "UTF-8");
            String searchUrl = "https://en.wikipedia.org/w/api.php?action=query&list=search"
                    + "&srsearch=" + encoded + "&format=json&srlimit=2";
            String searchBody = httpGet(searchUrl);
            if (!searchBody.isEmpty()) {
                JSONObject root = new JSONObject(searchBody);
                JSONObject queryObj = root.optJSONObject("query");
                JSONArray results = queryObj != null ? queryObj.optJSONArray("search") : null;
                if (results != null) {
                    for (int i = 0; i < Math.min(2, results.length()); i++) {
                        String title = results.getJSONObject(i).optString("title", "");
                        if (title.isEmpty()) continue;
                        String summary = fetchWikipediaSummary(title);
                        if (!summary.isEmpty()) {
                            context.append("[Wikipedia: ").append(title).append("]\n")
                                    .append(summary).append("\n\n");
                            sources.add("Wikipedia: " + title);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // Fall through gracefully if offline or Wikipedia is unreachable
        }

        // 2. DuckDuckGo Instant Answer API
        try {
            String encoded = URLEncoder.encode(clean, "UTF-8");
            String ddgUrl = "https://api.duckduckgo.com/?q=" + encoded
                    + "&format=json&no_html=1&skip_disambig=1";
            String ddgBody = httpGet(ddgUrl);
            if (!ddgBody.isEmpty()) {
                JSONObject ddg = new JSONObject(ddgBody);
                String abs = ddg.optString("AbstractText", "").trim();
                String absSrc = ddg.optString("AbstractSource", "").trim();
                if (!abs.isEmpty()) {
                    String label = absSrc.isEmpty() ? "DuckDuckGo" : absSrc;
                    if (!sources.contains("Wikipedia: " + ddg.optString("Heading", ""))) {
                        context.append("[").append(label).append("]\n")
                                .append(abs).append("\n\n");
                        sources.add(label);
                    }
                }
            }
        } catch (Exception ignored) {
            // Fall through gracefully
        }

        return new ResearchResult(context.toString().trim(), sources);
    }

    private static String fetchWikipediaSummary(String title) {
        try {
            String slug = URLEncoder.encode(title.replace(" ", "_"), "UTF-8").replace("+", "%20");
            String url = "https://en.wikipedia.org/api/rest_v1/page/summary/" + slug;
            String body = httpGet(url);
            if (body.isEmpty()) return "";
            JSONObject obj = new JSONObject(body);
            String extract = obj.optString("extract", "").trim();
            if (extract.length() > 900) {
                extract = extract.substring(0, 900) + "...";
            }
            return extract;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String cleanQuery(String raw) {
        if (raw == null) return "";
        String q = raw.trim().replaceAll("\\s+", " ");
        // Strip common conversational prefixes for sharper encyclopedia search
        q = q.replaceFirst("(?i)^(explain|teach me about|what is|what are|how does|how do|why does|why do|tell me about)\\s+", "");
        q = q.replaceAll("[?!.,]+$", "").trim();
        if (q.length() > 120) {
            q = q.substring(0, 120);
        }
        return q;
    }

    private static String httpGet(String urlString) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlString).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(6000);
            conn.setRequestProperty("User-Agent", "AhaBoard-Android/1.1 (educational-tutor)");
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return "";
            }
            return readAll(conn.getInputStream());
        } catch (Exception e) {
            return "";
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readAll(InputStream stream) {
        if (stream == null) return "";
        try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
