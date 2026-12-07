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
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gathers verified reference snippets from Wikipedia, DuckDuckGo, and KTU study sites
 * (ktunotes.in, keralanotes.com, ktustudents.in) so the tutor does not rely solely on model weights.
 */
public final class ResearchClient {

    private static final Pattern KTU_CODE_PATTERN =
            Pattern.compile("\\b(?:ktu|[a-z]{2,4}\\d{3}|module\\s*[1-5]|s[1-8]\\b)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DDG_RESULT_LINK =
            Pattern.compile("<a[^>]+class=\"result__a\"[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern DDG_RESULT_SNIPPET =
            Pattern.compile("<a[^>]+class=\"result__snippet\"[^>]*>(.*?)</a>", Pattern.DOTALL);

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
        if (clean.isEmpty() || isTooVague(clean)) {
            return new ResearchResult("", new ArrayList<>());
        }

        StringBuilder context = new StringBuilder();
        List<String> sources = new ArrayList<>();

        boolean isKtuQuery = KTU_CODE_PATTERN.matcher(query == null ? "" : query).find();

        // 1. KTU Notes & KTU Special Notes search when KTU / course codes / modules are mentioned
        if (isKtuQuery) {
            searchKtuSites(clean, context, sources);
        }

        // 2. Wikipedia search + summary
        try {
            String encoded = URLEncoder.encode(clean, "UTF-8");
            String searchUrl = "https://en.wikipedia.org/w/api.php?action=query&list=search"
                    + "&srsearch=" + encoded + "&format=json&srlimit=2";
            String searchBody = httpGet(searchUrl, "application/json");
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
        }

        // 3. DuckDuckGo Instant Answer API
        try {
            String encoded = URLEncoder.encode(clean, "UTF-8");
            String ddgUrl = "https://api.duckduckgo.com/?q=" + encoded
                    + "&format=json&no_html=1&skip_disambig=1";
            String ddgBody = httpGet(ddgUrl, "application/json");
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
        }

        return new ResearchResult(context.toString().trim(), sources);
    }

    private static void searchKtuSites(String cleanQuery, StringBuilder context, List<String> sources) {
        try {
            String ktuQ = "site:ktunotes.in OR site:keralanotes.com OR site:ktustudents.in " + cleanQuery;
            String encoded = URLEncoder.encode(ktuQ, "UTF-8");
            String html = httpGet("https://html.duckduckgo.com/html/?q=" + encoded, "text/html");
            if (html.isEmpty()) return;

            Matcher linkMatcher = DDG_RESULT_LINK.matcher(html);
            Matcher snipMatcher = DDG_RESULT_SNIPPET.matcher(html);

            int added = 0;
            while (linkMatcher.find() && added < 3) {
                String title = stripTags(linkMatcher.group(2));
                String snippet = snipMatcher.find() ? stripTags(snipMatcher.group(1)) : "";
                if (!title.isEmpty() && !snippet.isEmpty()) {
                    context.append("[KTU Notes: ").append(title).append("]\n")
                            .append(snippet).append("\n\n");
                    sources.add("KTU Notes: " + title);
                    added++;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static String fetchWikipediaSummary(String title) {
        try {
            String slug = URLEncoder.encode(title.replace(" ", "_"), "UTF-8").replace("+", "%20");
            String url = "https://en.wikipedia.org/api/rest_v1/page/summary/" + slug;
            String body = httpGet(url, "application/json");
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

    private static boolean isTooVague(String q) {
        String lower = q.toLowerCase(Locale.US).trim();
        return lower.length() < 3
                || "question".equals(lower)
                || "questions".equals(lower)
                || "solve".equals(lower)
                || "explain".equals(lower)
                || "help".equals(lower)
                || "answer".equals(lower)
                || "notes".equals(lower)
                || "exam".equals(lower)
                || "this".equals(lower);
    }

    private static String cleanQuery(String raw) {
        if (raw == null) return "";
        String q = raw.trim().replaceAll("\\s+", " ");
        q = q.replaceFirst("(?i)^(explain|teach me about|what is|what are|how does|how do|why does|why do|tell me about|solve)\\s+", "");
        q = q.replaceAll("[?!.,]+$", "").trim();
        if (q.length() > 120) {
            q = q.substring(0, 120);
        }
        return q;
    }

    private static String stripTags(String html) {
        if (html == null) return "";
        return html.replaceAll("(?s)<[^>]+>", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&nbsp;", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String httpGet(String urlString, String accept) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlString).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(6000);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept", accept);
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
