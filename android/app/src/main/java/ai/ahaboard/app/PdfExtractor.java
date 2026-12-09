package ai.ahaboard.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

/**
 * Pure-SDK PDF text extractor supporting uncompressed and FlateDecode PDF streams,
 * with readability filtering to reject CID/binary font garbage.
 */
public final class PdfExtractor {

    private static final Pattern STREAM_PATTERN =
            Pattern.compile("stream\\r?\\n([\\s\\S]*?)\\r?\\nendstream", Pattern.MULTILINE);
    private static final Pattern TEXT_OP_PATTERN =
            Pattern.compile("\\(([^()\\\\]*(?:\\\\.[^()\\\\]*)*)\\)\\s*(?:Tj|'|\\\")");
    private static final Pattern TJ_ARRAY_PATTERN =
            Pattern.compile("\\[(.*?)\\]\\s*TJ", Pattern.DOTALL);
    private static final Pattern HEX_TEXT_PATTERN =
            Pattern.compile("<([0-9A-Fa-f]{4,})>\\s*(?:Tj|'|\\\")");

    public static String extractText(InputStream in, int maxChars) throws IOException {
        byte[] rawBytes = readBytes(in, 6 * 1024 * 1024); // cap at 6 MB
        String latin = new String(rawBytes, StandardCharsets.ISO_8859_1);
        StringBuilder out = new StringBuilder();

        // 1. Check uncompressed PDF text operators
        extractTextOperators(latin, out, maxChars);

        // 2. Decompress FlateDecode streams and extract text operators
        Matcher m = STREAM_PATTERN.matcher(latin);
        while (m.find() && out.length() < maxChars) {
            int start = m.start(1);
            int end = m.end(1);
            if (end <= start) continue;
            byte[] compressed = new byte[end - start];
            System.arraycopy(rawBytes, start, compressed, 0, compressed.length);

            String chunk = tryInflate(compressed);
            if (chunk != null) {
                extractTextOperators(chunk, out, maxChars);
            }
        }

        String result = out.toString()
                .replaceAll("[ \\t]+", " ")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();

        if (!isReadableText(result)) {
            return "";
        }
        if (result.length() > maxChars) {
            result = result.substring(0, maxChars);
        }
        return result;
    }

    private static void extractTextOperators(String pdfChunk, StringBuilder out, int maxChars) {
        Matcher tj = TEXT_OP_PATTERN.matcher(pdfChunk);
        while (tj.find() && out.length() < maxChars) {
            String text = unescapePdfString(tj.group(1));
            if (isReadableToken(text)) {
                out.append(text).append(" ");
            }
        }

        Matcher arr = TJ_ARRAY_PATTERN.matcher(pdfChunk);
        while (arr.find() && out.length() < maxChars) {
            String inner = arr.group(1);
            Matcher part = Pattern.compile("\\(([^()\\\\]*(?:\\\\.[^()\\\\]*)*)\\)").matcher(inner);
            StringBuilder line = new StringBuilder();
            while (part.find()) {
                line.append(unescapePdfString(part.group(1)));
            }
            String s = line.toString().trim();
            if (isReadableToken(s)) {
                out.append(s).append("\n");
            }
        }

        Matcher hex = HEX_TEXT_PATTERN.matcher(pdfChunk);
        while (hex.find() && out.length() < maxChars) {
            String decoded = decodeHexPdfString(hex.group(1));
            if (isReadableToken(decoded)) {
                out.append(decoded).append(" ");
            }
        }
    }

    private static String decodeHexPdfString(String hex) {
        try {
            int len = hex.length();
            byte[] bytes = new byte[len / 2];
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            }
            if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
                return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
            }
            return new String(bytes, StandardCharsets.ISO_8859_1);
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isReadableToken(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty()) return false;
        int printable = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == ' ' || c == '.' || c == ','
                    || c == ':' || c == ';' || c == '-' || c == '+' || c == '='
                    || c == '(' || c == ')' || c == '?' || c == '/' || c == '\n') {
                printable++;
            }
        }
        return printable >= t.length() * 0.6;
    }

    private static boolean isReadableText(String s) {
        if (s == null || s.trim().length() < 40) return false;
        int lettersOrDigits = 0;
        int total = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c)) {
                total++;
                if (Character.isLetterOrDigit(c)) {
                    lettersOrDigits++;
                }
            }
        }
        if (total == 0 || (lettersOrDigits * 100 / total) < 50) return false;

        // Require multiple real alphabetic words so short random CID/binary strings are rejected
        int realWords = 0;
        for (String tok : s.trim().split("\\s+")) {
            if (tok.matches(".*[a-zA-Z]{2,}.*")) {
                realWords++;
                if (realWords >= 4) return true;
            }
        }
        return false;
    }

    private static String unescapePdfString(String s) {
        return s.replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t")
                .replace("\\(", "(")
                .replace("\\)", ")")
                .replace("\\\\", "\\");
    }

    private static String tryInflate(byte[] data) {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(data);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            while (!inflater.finished() && total < 2 * 1024 * 1024) {
                int count = inflater.inflate(buf);
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break;
                } else {
                    baos.write(buf, 0, count);
                    total += count;
                }
            }
            if (baos.size() == 0) return null;
            return new String(baos.toByteArray(), StandardCharsets.ISO_8859_1);
        } catch (Exception ignored) {
            return null;
        } finally {
            inflater.end();
        }
    }

    private static byte[] readBytes(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            int toWrite = Math.min(n, maxBytes - total);
            if (toWrite <= 0) break;
            baos.write(buf, 0, toWrite);
            total += toWrite;
        }
        return baos.toByteArray();
    }
}
