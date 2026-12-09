package ai.ahaboard.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Direct OpenAI-compatible SSE streaming client with grounded Wikipedia/DuckDuckGo research,
 * internal Teacher's Notes planning, and structured whiteboard + voice commands.
 */
public final class TutorClient {

    public static final String MODE_TOPIC = "topic";
    public static final String MODE_EXAM = "exam";
    public static final String MODE_HOMEWORK = "homework";

    private static final String SYSTEM_PROMPT =
            "You are ahaboard, a human-like AI whiteboard teacher. You think through a lesson plan first, then teach out loud while sketching step by step on a whiteboard.\n\n"
                    + "First, write a brief hidden plan inside [NOTES]...[/NOTES] with: the teaching order, the exact worked solution, and the classic mistake to watch for.\n"
                    + "Then output your lesson using ONLY these line prefixes (one command per line, plain text, no markdown):\n"
                    + "HEADER: <short board title>\n"
                    + "SPEAK: <natural spoken sentence explaining the current step like a warm teacher>\n"
                    + "WRITE: <concise handwritten line for the whiteboard, e.g. \"1) ...\", under 90 chars>\n"
                    + "DIAGRAM: <A> -> <B> -> <C>   (use when a flow or cause-effect diagram helps)\n"
                    + "GRAPH: y = <math expression in x> | <xMin>..<xMax>   (use for equations/curves, e.g. GRAPH: y = x^2 - 4 | -4..4)\n\n"
                    + "Rules:\n"
                    + "- Alternate SPEAK: and WRITE:/DIAGRAM:/GRAPH: so every board stroke is explained out loud.\n"
                    + "- Use the Verified Reference Material when provided so facts, dates, and formulas are accurate.\n"
                    + "- In Homework mode, NEVER give the final answer: give one hint, write the setup, and ask the student what move comes next.\n"
                    + "- End with one short SPEAK: check-in question.\n"
                    + "- Match the student's language.";

    public static final class ChatTurn {
        public final String role;
        public final String content;

        public ChatTurn(String role, String content) {
            this.role = role;
            this.content = content;
        }
    }

    public interface StreamListener {
        void onMeta(String modelLabel);
        void onSources(List<String> sources);
        void onNotes(String notes);
        void onBoardCommand(int type, String payload);
        void onSpeak(String text);
        void onDone(String rawAssistantText);
        void onError(String message);
    }

    public static String modeLabel(String mode) {
        if (MODE_EXAM.equals(mode)) return "Exam Prep";
        if (MODE_HOMEWORK.equals(mode)) return "Homework";
        return "Topic";
    }

    public static String modePlaceholder(String mode) {
        if (MODE_EXAM.equals(mode)) {
            return "Name the exam or paste your study guide…";
        }
        if (MODE_HOMEWORK.equals(mode)) {
            return "Type the homework problem you're stuck on…";
        }
        return "Ask anything you want taught on the whiteboard…";
    }

    private static String modeBrief(String mode) {
        if (MODE_EXAM.equals(mode)) {
            return "Run an exam review: cover the key points, flag the classic traps, and finish by quizzing the student.";
        }
        if (MODE_HOMEWORK.equals(mode)) {
            return "Do NOT give the final answer. Ask what the student would try first, give one hint at a time, and confirm each step.";
        }
        return "Teach the topic from first principles. Build up one idea at a time with a clear worked example.";
    }

    public static String chatEndpoint(String baseUrl) {
        String clean = AppSettings.cleanBaseUrl(baseUrl);
        if (clean.endsWith("/chat/completions")) {
            return clean;
        }
        return clean + "/chat/completions";
    }

    public static void streamLesson(
            AppSettings settings,
            String prompt,
            String mode,
            String attachedContext,
            List<ChatTurn> history,
            AtomicBoolean cancelled,
            StreamListener listener) {

        if (!settings.hasApiKey()) {
            listener.onError("System Error: No API key configured. Open API & Settings to connect your AI model.");
            return;
        }

        ResearchClient.ResearchResult research = null;
        if (settings.isWebResearchEnabled()) {
            research = ResearchClient.gather(prompt);
            if (!research.sources.isEmpty()) {
                listener.onSources(research.sources);
            }
        }

        if (cancelled.get()) return;

        HttpURLConnection conn = null;
        try {
            String endpoint = chatEndpoint(settings.getBaseUrl());
            if (!endpoint.startsWith("https://") && !isLocalHost(endpoint)) {
                listener.onError("Security Error: Refusing to send API key over unencrypted http://. Use https://.");
                return;
            }
            URL url = new URL(endpoint);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "text/event-stream, application/json");
            conn.setRequestProperty("Authorization", "Bearer " + settings.getApiKey());

            String system = SYSTEM_PROMPT;
            String custom = settings.getCustomPrompt();
            if (!custom.isEmpty()) {
                system = system + "\n\nAdditional tutor instructions:\n" + custom;
            }

            JSONArray messages = new JSONArray();
            messages.put(new JSONObject().put("role", "system").put("content", system));

            if (history != null) {
                int start = Math.max(0, history.size() - 8);
                for (int i = start; i < history.size(); i++) {
                    ChatTurn turn = history.get(i);
                    String content = turn.content == null ? "" : turn.content;
                    if (content.length() > 2000) content = content.substring(0, 2000);
                    messages.put(new JSONObject().put("role", turn.role).put("content", content));
                }
            }

            StringBuilder userContent = new StringBuilder();
            userContent.append("Mode: ").append(mode).append(". ").append(modeBrief(mode))
                    .append("\nRespond in ").append(settings.getLanguage()).append(".");
            if (research != null && research.hasData()) {
                userContent.append("\n\nVerified Reference Material (Wikipedia / Knowledge APIs):\n")
                        .append(research.contextText);
            }
            if (attachedContext != null && !attachedContext.trim().isEmpty()) {
                String ctx = attachedContext.trim();
                if (ctx.length() > 6000) ctx = ctx.substring(0, 6000);
                userContent.append("\n\nReference material attached by student:\n").append(ctx);
            }
            userContent.append("\n\nStudent: ").append(prompt);
            messages.put(new JSONObject().put("role", "user").put("content", userContent.toString()));

            JSONObject body = new JSONObject()
                    .put("model", settings.getModel())
                    .put("stream", true)
                    .put("temperature", (double) settings.getTemperature())
                    .put("max_tokens", 2500)
                    .put("messages", messages);

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                String detail = extractApiError(readAll(conn.getErrorStream()));
                listener.onError("System Error: API responded HTTP " + code
                        + (detail.isEmpty() ? "" : " (" + detail + ")"));
                return;
            }

            listener.onMeta(settings.getModel());

            LineParser parser = new LineParser(listener);
            StringBuilder fullRaw = new StringBuilder();
            StringBuilder nonStreamBuf = new StringBuilder();

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (!cancelled.get() && (line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty()) continue;

                    if (trimmed.startsWith("data:")) {
                        String raw = trimmed.substring(5).trim();
                        if ("[DONE]".equals(raw)) break;
                        try {
                            JSONObject json = new JSONObject(raw);
                            if (json.has("error")) {
                                listener.onError("System Error: " + extractApiError(raw));
                                return;
                            }
                            JSONArray choices = json.optJSONArray("choices");
                            if (choices == null || choices.length() == 0) continue;
                            JSONObject choice = choices.getJSONObject(0);
                            JSONObject delta = choice.optJSONObject("delta");
                            String chunk = null;
                            if (delta != null && delta.has("content") && !delta.isNull("content")) {
                                chunk = delta.getString("content");
                            } else {
                                JSONObject msg = choice.optJSONObject("message");
                                if (msg != null && msg.has("content") && !msg.isNull("content")) {
                                    chunk = msg.getString("content");
                                }
                            }
                            if (chunk != null && !chunk.isEmpty()) {
                                fullRaw.append(chunk);
                                parser.feed(chunk);
                            }
                        } catch (Exception ignored) {
                        }
                    } else {
                        // Some providers ignore stream=true and return plain JSON
                        nonStreamBuf.append(trimmed).append("\n");
                    }
                }
            }

            if (cancelled.get()) return;

            if (fullRaw.length() == 0 && nonStreamBuf.length() > 0) {
                String plain = nonStreamBuf.toString().trim();
                try {
                    JSONObject json = new JSONObject(plain);
                    if (json.has("error")) {
                        listener.onError("System Error: " + extractApiError(plain));
                        return;
                    }
                    JSONArray choices = json.optJSONArray("choices");
                    if (choices != null && choices.length() > 0) {
                        JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
                        if (msg != null) {
                            String content = msg.optString("content", "");
                            if (!content.isEmpty()) {
                                fullRaw.append(content);
                                parser.feed(content);
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }

            parser.flush();

            if (fullRaw.toString().trim().isEmpty()) {
                listener.onError("System Error: AI model returned no content. Check your API Base URL, Model Name, and API Key.");
                return;
            }

            listener.onDone(fullRaw.toString());
        } catch (Exception e) {
            if (!cancelled.get()) {
                listener.onError("System Error: " + (e.getMessage() != null ? e.getMessage() : "Connection failed"));
            }
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * Parses streaming chunks line-by-line into [NOTES], SPEAK, HEADER, WRITE, DIAGRAM, and GRAPH.
     */
    public static final class LineParser {
        private final StreamListener listener;
        private final StringBuilder lineBuf = new StringBuilder();
        private final StringBuilder notesBuf = new StringBuilder();
        private boolean inNotes = false;
        private boolean inThink = false;

        public LineParser(StreamListener listener) {
            this.listener = listener;
        }

        public void feed(String chunk) {
            for (int i = 0; i < chunk.length(); i++) {
                char c = chunk.charAt(i);
                if (c == '\n') {
                    processLine(lineBuf.toString());
                    lineBuf.setLength(0);
                } else if (c != '\r') {
                    lineBuf.append(c);
                }
            }
        }

        public void flush() {
            if (lineBuf.length() > 0) {
                processLine(lineBuf.toString());
                lineBuf.setLength(0);
            }
            if (inNotes && notesBuf.length() > 0) {
                inNotes = false;
                listener.onNotes(notesBuf.toString().trim());
                notesBuf.setLength(0);
            }
        }

        private void processLine(String rawLine) {
            String line = rawLine.trim();
            if (line.isEmpty()) return;

            // Filter <think>...</think> reasoning blocks emitted by thinking models
            if (line.contains("<think>")) {
                inThink = true;
                if (line.contains("</think>")) {
                    inThink = false;
                    String after = line.substring(line.indexOf("</think>") + 8).trim();
                    if (!after.isEmpty()) processLine(after);
                }
                return;
            }
            if (inThink) {
                if (line.contains("</think>")) {
                    inThink = false;
                    String after = line.substring(line.indexOf("</think>") + 8).trim();
                    if (!after.isEmpty()) processLine(after);
                }
                return;
            }

            // Strip optional markdown bullet/bold around command prefixes
            String normalized = line.replaceFirst("^[-*]\\s+", "").replace("**", "").trim();

            if (normalized.contains("[NOTES]")) {
                inNotes = true;
                String after = normalized.substring(normalized.indexOf("[NOTES]") + 7).trim();
                if (!after.isEmpty()) notesBuf.append(after).append("\n");
                return;
            }
            if (inNotes) {
                if (normalized.contains("[/NOTES]")) {
                    String before = normalized.substring(0, normalized.indexOf("[/NOTES]")).trim();
                    if (!before.isEmpty()) notesBuf.append(before).append("\n");
                    inNotes = false;
                    listener.onNotes(notesBuf.toString().trim());
                    notesBuf.setLength(0);
                    return;
                }
                // Safety: if model forgot [/NOTES] and started teaching, auto-close notes
                if (startsWithCommand(normalized)) {
                    inNotes = false;
                    if (notesBuf.length() > 0) {
                        listener.onNotes(notesBuf.toString().trim());
                        notesBuf.setLength(0);
                    }
                } else {
                    notesBuf.append(line).append("\n");
                    return;
                }
            }

            String upper = normalized.toUpperCase();
            if (upper.startsWith("HEADER:")) {
                listener.onBoardCommand(WhiteboardView.TYPE_HEADER, normalized.substring(7).trim());
            } else if (upper.startsWith("SPEAK:")) {
                listener.onSpeak(normalized.substring(6).trim());
            } else if (upper.startsWith("WRITE:")) {
                listener.onBoardCommand(WhiteboardView.TYPE_WRITE, normalized.substring(6).trim());
            } else if (upper.startsWith("GRAPH:")) {
                listener.onBoardCommand(WhiteboardView.TYPE_GRAPH, normalized.substring(6).trim());
            } else if (upper.startsWith("DIAGRAM:")) {
                listener.onBoardCommand(WhiteboardView.TYPE_DIAGRAM, normalized.substring(8).trim());
            } else {
                listener.onBoardCommand(WhiteboardView.TYPE_WRITE, line);
            }
        }

        private static boolean startsWithCommand(String s) {
            String u = s.toUpperCase();
            return u.startsWith("HEADER:") || u.startsWith("SPEAK:")
                    || u.startsWith("WRITE:") || u.startsWith("GRAPH:") || u.startsWith("DIAGRAM:");
        }
    }

    public static String testConnection(String baseUrl, String apiKey, String model) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return "Enter an API key first.";
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(chatEndpoint(baseUrl));
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());

            JSONArray messages = new JSONArray();
            messages.put(new JSONObject().put("role", "user").put("content", "Reply with OK."));

            JSONObject body = new JSONObject()
                    .put("model", model == null || model.trim().isEmpty() ? AppSettings.DEFAULT_MODEL : model.trim())
                    .put("stream", false)
                    .put("max_tokens", 16)
                    .put("messages", messages);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                String resp = readAll(conn.getInputStream());
                if (resp.contains("\"error\"")) {
                    return extractApiError(resp);
                }
                return null;
            }
            String detail = extractApiError(readAll(conn.getErrorStream()));
            return "HTTP " + code + (detail.isEmpty() ? "" : ": " + detail);
        } catch (Exception e) {
            return e.getMessage() != null ? e.getMessage() : "Connection failed";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static String fetchUrlText(String rawUrl) throws IOException {
        String urlText = rawUrl == null ? "" : rawUrl.trim();
        if (urlText.isEmpty()) {
            throw new IOException("URL is empty");
        }
        if (!urlText.startsWith("http://") && !urlText.startsWith("https://")) {
            urlText = "https://" + urlText;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlText).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.8");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("Site returned HTTP " + code);
            }
            String body = readAll(conn.getInputStream());
            String stripped = body
                    .replaceAll("(?is)<script[^>]*>.*?</script>", " ")
                    .replaceAll("(?is)<style[^>]*>.*?</style>", " ")
                    .replaceAll("(?is)<noscript[^>]*>.*?</noscript>", " ")
                    .replaceAll("(?is)<svg[^>]*>.*?</svg>", " ")
                    .replaceAll("(?is)<nav[^>]*>.*?</nav>", " ")
                    .replaceAll("(?is)<footer[^>]*>.*?</footer>", " ")
                    .replaceAll("(?s)<[^>]+>", " ")
                    .replace("&amp;", "&")
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .replace("&quot;", "\"")
                    .replace("&#39;", "'")
                    .replace("&nbsp;", " ")
                    .replaceAll("\\s+", " ")
                    .trim();
            if (stripped.isEmpty()) {
                throw new IOException("No readable text found at that URL");
            }
            if (stripped.length() > 6000) stripped = stripped.substring(0, 6000);
            return stripped;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean isLocalHost(String url) {
        String u = url.toLowerCase();
        return u.startsWith("http://localhost")
                || u.startsWith("http://127.0.0.1")
                || u.startsWith("http://192.168.")
                || u.startsWith("http://10.");
    }

    private static String extractApiError(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        try {
            JSONObject obj = new JSONObject(raw);
            JSONObject err = obj.optJSONObject("error");
            if (err != null) {
                String msg = err.optString("message", "").trim();
                if (!msg.isEmpty()) return msg;
            }
            String msg = obj.optString("message", "").trim();
            if (!msg.isEmpty()) return msg;
        } catch (Exception ignored) {
        }
        String trimmed = raw.trim();
        return trimmed.length() > 220 ? trimmed.substring(0, 220) : trimmed;
    }

    private static String readAll(InputStream stream) {
        if (stream == null) return "";
        try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append("\n");
            }
            return sb.toString();
        } catch (IOException ignored) {
            return "";
        }
    }
}
