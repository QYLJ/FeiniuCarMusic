package com.feiniu.carmusic.data;

import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Signs /music/api/v1 requests with the authx header expected by fnOS Music gateways. */
public final class FnMusicAuthx {
    static final String AUTH_PREFIX = "NDzZTVxnRKP8Z0jXg1VAMonaG8akvh";
    static final String MUSIC_API_KEY = "6D5602D4-A342-4799-A0F0-BB795E7167D0";
    private static final SecureRandom RANDOM = new SecureRandom();

    private FnMusicAuthx() {
    }

    public static String sign(URL url, String method, String body) {
        String nonce = String.format(Locale.US, "%06d", 100000 + RANDOM.nextInt(900000));
        String timestamp = Long.toString(System.currentTimeMillis());
        String path = url.getPath();
        if (path == null || path.length() == 0) path = "/";
        return sign(method, path, parseRawQuery(url.getQuery()), body, nonce, timestamp);
    }

    static String sign(String method, String encodedPath, List<String[]> queryPairs,
                       String body, String nonce, String timestamp) {
        String dataPayload;
        if ("GET".equalsIgnoreCase(method)) {
            dataPayload = canonicalGetPayload(queryPairs);
        } else {
            dataPayload = body == null ? "" : body;
        }
        String dataHash = md5Hex(dataPayload);
        String path = encodedPath == null || encodedPath.length() == 0 ? "/" : encodedPath;
        String signingText = AUTH_PREFIX + "_" + path + "_" + nonce + "_"
                + timestamp + "_" + dataHash + "_" + MUSIC_API_KEY;
        return "nonce=" + nonce + "&timestamp=" + timestamp + "&sign=" + md5Hex(signingText);
    }

    static List<String[]> parseRawQuery(String rawQuery) {
        List<String[]> pairs = new ArrayList<String[]>();
        if (rawQuery == null || rawQuery.length() == 0) return pairs;
        String[] parts = rawQuery.split("&");
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.length() == 0) continue;
            int eq = part.indexOf('=');
            String rawKey = eq >= 0 ? part.substring(0, eq) : part;
            String rawValue = eq >= 0 ? part.substring(eq + 1) : "";
            pairs.add(new String[]{decodeComponent(rawKey), decodeComponent(rawValue)});
        }
        return pairs;
    }

    private static String canonicalGetPayload(List<String[]> queryPairs) {
        if (queryPairs == null || queryPairs.isEmpty()) return "";
        TreeMap<String, String> sorted = new TreeMap<String, String>();
        for (int i = 0; i < queryPairs.size(); i++) {
            String[] pair = queryPairs.get(i);
            if (pair == null || pair.length < 2 || pair[0] == null) continue;
            String value = pair[1] == null ? "" : pair[1];
            if ("undefined".equals(value) || "null".equals(value)) continue;
            sorted.put(pair[0], value);
        }
        if (sorted.isEmpty()) return "";
        StringBuilder encoded = new StringBuilder();
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            if (encoded.length() > 0) encoded.append('&');
            encoded.append(encodeComponent(entry.getKey()))
                    .append('=')
                    .append(encodeComponent(entry.getValue()));
        }
        return decodeComponent(encoded.toString());
    }

    private static String encodeComponent(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (Exception error) {
            return value;
        }
    }

    private static String decodeComponent(String value) {
        try {
            return URLDecoder.decode(value.replace("+", "%2B"), "UTF-8");
        } catch (Exception error) {
            return value;
        }
    }

    static String md5Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest((text == null ? "" : text).getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (int i = 0; i < bytes.length; i++) {
                hex.append(String.format(Locale.US, "%02x", bytes[i] & 0xff));
            }
            return hex.toString();
        } catch (Exception error) {
            throw new IllegalStateException("MD5 unavailable", error);
        }
    }
}
