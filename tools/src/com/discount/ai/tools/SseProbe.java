package com.discount.ai.tools;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * Bounded SSE probe: opens an SSE endpoint, reads the first N lines, prints them, and closes.
 *
 * <p>Why this exists: {@code /mcp/sse} holds the connection open forever (that is what SSE does),
 * so a normal HTTP client blocks until its timeout. This probe reads only the handshake and exits.
 *
 * <p>Usage: java com.discount.ai.tools.SseProbe &lt;url&gt; [maxLines] [readTimeoutMs]
 */
public final class SseProbe {

    public static void main(String[] args) throws Exception {
        String url = args.length > 0 ? args[0] : "http://localhost:8080/mcp/sse";
        int maxLines = args.length > 1 ? Integer.parseInt(args[1]) : 6;
        int timeoutMs = args.length > 2 ? Integer.parseInt(args[2]) : 8000;

        HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Accept", "text/event-stream");
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(timeoutMs);

        int status = conn.getResponseCode();
        System.out.println("HTTP " + status);
        System.out.println("Content-Type: " + conn.getContentType());

        if (status != 200) {
            System.out.println("---- body ----");
            try (BufferedReader err = new BufferedReader(
                    new InputStreamReader(conn.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                int n = 0;
                while ((line = err.readLine()) != null && n++ < maxLines) {
                    System.out.println(line);
                }
            }
            return;
        }

        System.out.println("---- first " + maxLines + " lines ----");
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            int n = 0;
            while (n < maxLines && (line = r.readLine()) != null) {
                System.out.println(line);
                n++;
                // an SSE handshake ends with a blank line; stop as soon as we have one event
                if (line.isEmpty() && n > 1) {
                    break;
                }
            }
        } catch (java.net.SocketTimeoutException e) {
            System.out.println("(read timeout after " + timeoutMs + "ms - stream stays open, which is normal for SSE)");
        } finally {
            conn.disconnect();
        }
    }
}
