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
import java.util.ArrayList;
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
        void onMeta(String modelLabel, boolean isDemo);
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

        ResearchClient.ResearchResult research = new ResearchClient.ResearchResult("", new ArrayList<>());
        if (settings.isWebResearchEnabled()) {
            research = ResearchClient.gather(prompt);
            if (!research.sources.isEmpty()) {
                listener.onSources(research.sources);
            }
        }

        if (cancelled.get()) return;

        if (!settings.hasApiKey()) {
            listener.onMeta("demo-tutor", true);
            streamDemo(prompt, mode, research, cancelled, listener);
            return;
        }

        HttpURLConnection conn = null;
        try {
            URL url = new URL(chatEndpoint(settings.getBaseUrl()));
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(45000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "text/event-stream");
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
                    if (content.length() > 2000) {
                        content = content.substring(0, 2000);
                    }
                    messages.put(new JSONObject().put("role", turn.role).put("content", content));
                }
            }

            StringBuilder userContent = new StringBuilder();
            userContent.append("Mode: ").append(mode).append(". ").append(modeBrief(mode))
                    .append("\nRespond in ").append(settings.getLanguage()).append(".");
            if (research.hasData()) {
                userContent.append("\n\nVerified Reference Material (Wikipedia / Knowledge APIs):\n")
                        .append(research.contextText);
            }
            if (attachedContext != null && !attachedContext.trim().isEmpty()) {
                String ctx = attachedContext.trim();
                if (ctx.length() > 4000) ctx = ctx.substring(0, 4000);
                userContent.append("\n\nReference material attached by student:\n").append(ctx);
            }
            userContent.append("\n\nStudent: ").append(prompt);
            messages.put(new JSONObject().put("role", "user").put("content", userContent.toString()));

            JSONObject body = new JSONObject()
                    .put("model", settings.getModel())
                    .put("stream", true)
                    .put("temperature", (double) settings.getTemperature())
                    .put("max_tokens", 1100)
                    .put("messages", messages);

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                String detail = readAll(conn.getErrorStream());
                if (detail.length() > 260) detail = detail.substring(0, 260);
                listener.onError("API responded HTTP " + code + (detail.isEmpty() ? "" : ": " + detail));
                return;
            }

            listener.onMeta(settings.getModel(), false);

            LineParser parser = new LineParser(listener);
            StringBuilder fullRaw = new StringBuilder();

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (!cancelled.get() && (line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.startsWith("data:")) continue;
                    String raw = trimmed.substring(5).trim();
                    if ("[DONE]".equals(raw)) break;
                    try {
                        JSONObject json = new JSONObject(raw);
                        JSONArray choices = json.optJSONArray("choices");
                        if (choices == null || choices.length() == 0) continue;
                        JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
                        if (delta == null) continue;
                        if (delta.has("content") && !delta.isNull("content")) {
                            String chunk = delta.getString("content");
                            if (!chunk.isEmpty()) {
                                fullRaw.append(chunk);
                                parser.feed(chunk);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
            }

            if (!cancelled.get()) {
                parser.flush();
                listener.onDone(fullRaw.toString());
            }
        } catch (Exception e) {
            if (!cancelled.get()) {
                listener.onError(e.getMessage() != null ? e.getMessage() : "Connection failed");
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
    private static final class LineParser {
        private final StreamListener listener;
        private final StringBuilder lineBuf = new StringBuilder();
        private final StringBuilder notesBuf = new StringBuilder();
        private boolean inNotes = false;

        LineParser(StreamListener listener) {
            this.listener = listener;
        }

        void feed(String chunk) {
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

        void flush() {
            if (lineBuf.length() > 0) {
                processLine(lineBuf.toString());
                lineBuf.setLength(0);
            }
        }

        private void processLine(String rawLine) {
            String line = rawLine.trim();
            if (line.isEmpty()) return;

            if (line.contains("[NOTES]")) {
                inNotes = true;
                String after = line.substring(line.indexOf("[NOTES]") + 7).trim();
                if (!after.isEmpty()) notesBuf.append(after).append("\n");
                return;
            }
            if (inNotes) {
                if (line.contains("[/NOTES]")) {
                    String before = line.substring(0, line.indexOf("[/NOTES]")).trim();
                    if (!before.isEmpty()) notesBuf.append(before).append("\n");
                    inNotes = false;
                    listener.onNotes(notesBuf.toString().trim());
                } else {
                    notesBuf.append(line).append("\n");
                }
                return;
            }

            if (line.startsWith("HEADER:")) {
                listener.onBoardCommand(WhiteboardView.TYPE_HEADER, line.substring(7).trim());
            } else if (line.startsWith("SPEAK:")) {
                listener.onSpeak(line.substring(6).trim());
            } else if (line.startsWith("WRITE:")) {
                listener.onBoardCommand(WhiteboardView.TYPE_WRITE, line.substring(6).trim());
            } else if (line.startsWith("GRAPH:")) {
                listener.onBoardCommand(WhiteboardView.TYPE_GRAPH, line.substring(6).trim());
            } else if (line.startsWith("DIAGRAM:")) {
                listener.onBoardCommand(WhiteboardView.TYPE_DIAGRAM, line.substring(8).trim());
            } else {
                // Fallback if model outputs plain text
                listener.onBoardCommand(WhiteboardView.TYPE_WRITE, line);
            }
        }
    }

    public static String testConnection(String baseUrl, String apiKey, String model) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return "Enter an API key first (or leave blank to use Demo Mode).";
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(chatEndpoint(baseUrl));
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());

            JSONArray messages = new JSONArray();
            messages.put(new JSONObject().put("role", "user").put("content", "Reply with OK."));

            JSONObject body = new JSONObject()
                    .put("model", model == null || model.trim().isEmpty() ? AppSettings.DEFAULT_MODEL : model.trim())
                    .put("stream", false)
                    .put("max_tokens", 5)
                    .put("messages", messages);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                return null;
            }
            String detail = readAll(conn.getErrorStream());
            if (detail.length() > 220) detail = detail.substring(0, 220);
            return "HTTP " + code + (detail.isEmpty() ? "" : ": " + detail);
        } catch (Exception e) {
            return e.getMessage() != null ? e.getMessage() : "Connection failed";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void streamDemo(
            String prompt,
            String mode,
            ResearchClient.ResearchResult research,
            AtomicBoolean cancelled,
            StreamListener listener) {
        String topic = prompt.trim().replaceAll("\\s+", " ");
        if (topic.length() > 90) topic = topic.substring(0, 90);
        if (topic.isEmpty()) topic = "Lesson";

        listener.onNotes("Plan:\n1. Introduce core concept\n2. Draw diagram & curve\n3. Check understanding");

        List<String> script = new ArrayList<>();
        script.add("HEADER: " + topic);
        script.add("SPEAK: Let's break this down step by step on the whiteboard.");
        if (research.hasData()) {
            String snippet = research.contextText.replace("\n", " ");
            if (snippet.length() > 140) snippet = snippet.substring(0, 140) + "...";
            script.add("WRITE: Verified note: " + snippet);
            script.add("SPEAK: I pulled a quick reference note from Wikipedia to keep our facts exact.");
        }
        if (MODE_HOMEWORK.equals(mode)) {
            script.add("WRITE: 1) Write what is given and what you want to find.");
            script.add("SPEAK: First, let's list what we know and what we want to isolate.");
            script.add("DIAGRAM: Given -> Isolate -> Check");
            script.add("WRITE: 2) Undo operations in reverse order, one per line.");
            script.add("SPEAK: What would you move first? Try that step and tell me!");
        } else {
            script.add("WRITE: 1) Core idea: start from first principles.");
            script.add("DIAGRAM: Input -> Rule -> Result");
            script.add("SPEAK: Notice how each step connects to the next.");
            script.add("GRAPH: y = x^2 - 2 | -3..3");
            script.add("WRITE: 2) Here is the curve plotted accurately on the board.");
            script.add("SPEAK: Demo mode is active. Add your API key in Settings for live custom lessons. What part should we zoom in on?");
        }

        LineParser parser = new LineParser(listener);
        StringBuilder raw = new StringBuilder();
        for (String line : script) {
            if (cancelled.get()) return;
            raw.append(line).append("\n");
            parser.feed(line + "\n");
            try {
                Thread.sleep(320);
            } catch (InterruptedException ignored) {
                return;
            }
        }
        if (!cancelled.get()) {
            listener.onDone(raw.toString());
        }
    }

    public static String fetchUrlText(String rawUrl) throws IOException {
        String urlText = rawUrl == null ? "" : rawUrl.trim();
        if (!urlText.startsWith("http://") && !urlText.startsWith("https://")) {
            urlText = "https://" + urlText;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlText).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", "AhaBoard-Android/1.1");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            String body = readAll(conn.getInputStream());
            String stripped = body
                    .replaceAll("(?is)<script[^>]*>.*?</script>", " ")
                    .replaceAll("(?is)<style[^>]*>.*?</style>", " ")
                    .replaceAll("(?s)<[^>]+>", " ")
                    .replaceAll("\\s+", " ")
                    .trim();
            if (stripped.length() > 4000) stripped = stripped.substring(0, 4000);
            return stripped;
        } finally {
            if (conn != null) conn.disconnect();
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
        } catch (IOException ignored) {
            return "";
        }
    }
}
