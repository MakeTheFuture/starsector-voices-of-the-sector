package com.makethefuture.voicesofthesector;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/** HTTP client for the sidecar's /v1/ignore endpoints (GET list, POST add, DELETE ?text= one / DELETE all). */
public final class SidecarIgnoreClient implements IgnoreList.Remote {

    private final VoiceoverConfig config;

    public SidecarIgnoreClient(VoiceoverConfig config) {
        this.config = config;
    }

    private String endpoint() {
        return VoiceoverConfig.normalizeUrl(config.getSidecarUrl()) + "/v1/ignore";
    }

    @Override
    public List<String> fetchAll() throws Exception {
        String body = request("GET", endpoint(), null);
        JSONObject root = new JSONObject(body);
        JSONArray arr = root.optJSONArray("lines");
        List<String> out = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                Object o = arr.get(i);
                if (o instanceof JSONObject jo) {
                    String t = jo.optString("text", "");
                    if (!t.isEmpty()) out.add(t);
                } else if (o instanceof String s && !s.isEmpty()) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    @Override
    public void add(String text) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("text", text);
        request("POST", endpoint(), payload.toString());
    }

    @Override
    public void remove(String text) throws Exception {
        request("DELETE", endpoint() + "?text=" + URLEncoder.encode(text, StandardCharsets.UTF_8), null);
    }

    @Override
    public void clear() throws Exception {
        request("DELETE", endpoint(), null);
    }

    private static String request(String method, String url, String jsonBody) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("Accept", "application/json");
            if (jsonBody != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new java.io.IOException("HTTP " + code + " from " + method + " " + url);
            }
            byte[] out = new byte[4096];
            int total = 0;
            try (InputStream is = conn.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) != -1) {
                    if (total + n > out.length) {
                        out = java.util.Arrays.copyOf(out, Math.max(out.length * 2, total + n));
                    }
                    System.arraycopy(buf, 0, out, total, n);
                    total += n;
                }
            }
            return new String(out, 0, total, StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }
}
