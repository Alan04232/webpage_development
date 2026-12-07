package ai.ahaboard.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

/**
 * Pure-SDK PDF text extractor supporting uncompressed and FlateDecode PDF streams.
 */
public final class PdfExtractor {

    private static final Pattern STREAM_PATTERN =
            Pattern.compile("stream\\r?\\n([\\s\\S]*?)\\r?\\nendstream", Pattern.MULTILINE);
    private static final Pattern TEXT_OP_PATTERN =
            Pattern.compile("\\(([^()\\\\]*(?:\\\\.[^()\\\\]*)*)\\)\\s*(?:Tj|'|\\\")");
    private static final Pattern TJ_ARRAY_PATTERN =
            Pattern.compile("\\[(.*?)\\]\\s*TJ", Pattern.DOTALL);

    public static String extractText(InputStream in, int maxChars) throws IOException {
        byte[] rawBytes = readBytes(in, 4 * 1024 * 1024); // cap at 4 MB
        String latin = new String(rawBytes, StandardCharsets.ISO_8859_1);
        StringBuilder out = new StringBuilder();

        // 1. Check for text operators directly in uncompressed PDFs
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

        String result = out.toString().replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").trim();
        if (result.length() > maxChars) {
            result = result.substring(0, maxChars);
        }
        return result;
    }

    private static void extractTextOperators(String pdfChunk, StringBuilder out, int maxChars) {
        Matcher tj = TEXT_OP_PATTERN.matcher(pdfChunk);
        while (tj.find() && out.length() < maxChars) {
            String text = unescapePdfString(tj.group(1));
            if (!text.trim().isEmpty()) {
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
            if (!s.isEmpty()) {
                out.append(s).append("\n");
            }
        }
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
