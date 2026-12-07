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
 * Direct OpenAI-compatible SSE streaming client + offline demo fallback.
 */
public final class TutorClient {

    public static final String MODE_TOPIC = "topic";
    public static final String MODE_EXAM = "exam";
    public static final String MODE_HOMEWORK = "homework";

    public static final String[][] SUGGESTIONS = {
            {"Math", "What is a derivative, really?"},
            {"Astronomy", "Why does the moon have phases?"},
            {"Biology", "How does a vaccine teach your immune system?"},
            {"Physics", "Why is the sky blue but sunsets red?"},
            {"Biology", "What actually happens in photosynthesis?"}
    };

    private static final String SYSTEM_PROMPT =
            "You are ahaboard, an AI whiteboard tutor. You explain out loud while sketching the lesson step by step on a whiteboard.\n\n"
                    + "Rules:\n"
                    + "- Write the board in short lines. Use plain text only: no markdown tables, no code fences, no headings with \"#\".\n"
                    + "- Number the steps that belong on the board, e.g. \"1) ...\" and keep each line under ~110 characters.\n"
                    + "- Draw with words where a diagram would go: describe axes, arrows, forces, or a sketch in a few characters. Keep the sketch small and readable.\n"
                    + "- Never dump the answer to homework in one go. Ask the student to attempt the next step.\n"
                    + "- End with one short question to check understanding and a one-line \"Next up:\" suggestion.\n"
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
        void onDelta(String chunk);
        void onDone();
        void onError(String message);
    }

    public static String modeLabel(String mode) {
        if (MODE_EXAM.equals(mode)) return "Exam Prep";
        if (MODE_HOMEWORK.equals(mode)) return "Homework";
        return "Topic";
    }

    public static String modePlaceholder(String mode) {
        if (MODE_EXAM.equals(mode)) {
            return "Paste your study guide, or name the exam you're cramming for.\n(e.g., 'Biology midterm: heredity and evolution')";
        }
        if (MODE_HOMEWORK.equals(mode)) {
            return "Type the problem you're stuck on.\n(e.g., '2x + 5 = 17')";
        }
        return "What topic would you like to learn?\n(e.g., 'Teach me about photosynthesis' or 'Explain quadratic equations')";
    }

    private static String modeBrief(String mode) {
        if (MODE_EXAM.equals(mode)) {
            return "Run an exam review: cover the key points, flag the classic traps, and finish by quizzing the student on the shaky bits.";
        }
        if (MODE_HOMEWORK.equals(mode)) {
            return "Do NOT give the final answer. Ask what the student would try first, give one hint at a time, and confirm each step before moving on.";
        }
        return "Teach the topic from first principles. Build up one idea at a time and give a small worked example.";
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
            listener.onMeta("demo-lesson", true);
            streamDemo(prompt, mode, cancelled, listener);
            return;
        }

        HttpURLConnection conn = null;
        try {
            String endpoint = chatEndpoint(settings.getBaseUrl());
            URL url = new URL(endpoint);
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
            if (attachedContext != null && !attachedContext.trim().isEmpty()) {
                String ctx = attachedContext.trim();
                if (ctx.length() > 4000) {
                    ctx = ctx.substring(0, 4000);
                }
                userContent.append("\n\nReference material attached by student:\n").append(ctx);
            }
            userContent.append("\n\nStudent: ").append(prompt);
            messages.put(new JSONObject().put("role", "user").put("content", userContent.toString()));

            JSONObject body = new JSONObject()
                    .put("model", settings.getModel())
                    .put("stream", true)
                    .put("temperature", (double) settings.getTemperature())
                    .put("max_tokens", 900)
                    .put("messages", messages);

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                String detail = readAll(conn.getErrorStream());
                if (detail.length() > 260) {
                    detail = detail.substring(0, 260);
                }
                listener.onError("API responded HTTP " + code + (detail.isEmpty() ? "" : ": " + detail));
                return;
            }

            listener.onMeta(settings.getModel(), false);

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (!cancelled.get() && (line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.startsWith("data:")) {
                        continue;
                    }
                    String raw = trimmed.substring(5).trim();
                    if ("[DONE]".equals(raw)) {
                        break;
                    }
                    try {
                        JSONObject json = new JSONObject(raw);
                        JSONArray choices = json.optJSONArray("choices");
                        if (choices == null || choices.length() == 0) continue;
                        JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
                        if (delta == null) continue;
                        if (delta.has("content") && !delta.isNull("content")) {
                            String chunk = delta.getString("content");
                            if (!chunk.isEmpty()) {
                                listener.onDelta(chunk);
                            }
                        }
                    } catch (Exception ignored) {
                        // ignore keep-alive or partial metadata frames
                    }
                }
            }

            if (!cancelled.get()) {
                listener.onDone();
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
     * Tests the configured endpoint/key/model with a minimal completion request.
     * Returns null on success, or an error description on failure.
     */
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
            if (detail.length() > 220) {
                detail = detail.substring(0, 220);
            }
            return "HTTP " + code + (detail.isEmpty() ? "" : ": " + detail);
        } catch (Exception e) {
            return e.getMessage() != null ? e.getMessage() : "Connection failed";
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static void streamDemo(
            String prompt,
            String mode,
            AtomicBoolean cancelled,
            StreamListener listener) {
        String topic = prompt.trim().replaceAll("\\s+", " ");
        if (topic.length() > 110) {
            topic = topic.substring(0, 110);
        }
        if (topic.isEmpty()) {
            topic = "this topic";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Demo mode: add your API key in Settings to stream live AI lessons.\n\n");
        sb.append(MODE_HOMEWORK.equals(mode) ? "Homework: " : "Board: ").append(topic).append("\n\n");

        if (MODE_HOMEWORK.equals(mode)) {
            sb.append("1) Write down what you are given and what you want.\n");
            sb.append("2) Ask: what is happening to the thing you want to isolate?\n");
            sb.append("3) Undo it in reverse order, one move per line.\n");
            sb.append("4) Substitute your value back in and check it.\n\n");
            sb.append("Before I say anything else: what would you move first? Try that line yourself and I will check it.\n\n");
            sb.append("Next up: the same problem with one extra term.");
        } else {
            sb.append("1) Start from what you already know\n");
            sb.append("2) Name the one idea the rest hangs on\n");
            sb.append("3) Draw it: axes, arrow, or a small sketch\n");
            sb.append("4) Work one example slowly, line by line\n");
            sb.append("5) Spot the classic trap, and why it catches people\n\n");
            sb.append("Quick check: in your own words, what is the one step that makes this work?\n\n");
            sb.append("Next up: a slightly harder example with the same idea.");
        }

        String[] tokens = sb.toString().split("(?<=\\s)");
        for (String token : tokens) {
            if (cancelled.get()) {
                return;
            }
            listener.onDelta(token);
            try {
                Thread.sleep(28);
            } catch (InterruptedException ignored) {
                return;
            }
        }
        if (!cancelled.get()) {
            listener.onDone();
        }
    }

    /**
     * Fetches a webpage or text URL and returns plain readable text (up to 4000 chars).
     */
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
            conn.setRequestProperty("User-Agent", "AhaBoard-Android/1.0");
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
            if (stripped.length() > 4000) {
                stripped = stripped.substring(0, 4000);
            }
            return stripped;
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
        } catch (IOException ignored) {
            return "";
        }
    }
}
