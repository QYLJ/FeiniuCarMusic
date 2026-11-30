package com.feiniu.carmusic.data;

import java.io.IOException;
import java.io.InputStream;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Keeps the FN Connect gateway routing session separate from music authentication. */
final class FnRelaySession {
    private static final String[] OFFICIAL_DOMAINS = {"fnos.net", "5ddd.com", "trzznas.com"};
    private final Map<String, CookieManager> gateways = new HashMap<String, CookieManager>();

    synchronized void prepare(URL url) throws IOException {
        prepare(url, "");
    }

    synchronized void prepare(URL url, String fnId) throws IOException {
        String referer = directoryReferer(url, fnId);
        if (referer.length() == 0 || gateways.containsKey(origin(url))) return;
        bootstrap(new URL(origin(url) + "/music/"), referer);
    }

    synchronized void invalidate(URL url) {
        if (url != null) gateways.remove(origin(url));
    }

    // Package visibility lets local gateway tests exercise the same HTTP exchange.
    synchronized void bootstrap(URL entry, String referer) throws IOException {
        CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
        URL current = entry;
        String refererOrigin = refererOrigin(referer);
        for (int hop = 0; hop < 4; hop++) {
            HttpURLConnection connection = (HttpURLConnection) current.openConnection();
            try {
                TlsCompat.configure(connection);
                connection.setConnectTimeout(7000);
                connection.setReadTimeout(9000);
                connection.setUseCaches(false);
                connection.setInstanceFollowRedirects(false);
                if (refererOrigin.length() > 0) connection.setRequestProperty("Origin", refererOrigin);
                connection.setRequestProperty("Referer", referer);
                connection.setRequestProperty("User-Agent", "FeiniuCarMusic Android");
                connection.setRequestProperty("Accept", "text/html, */*");
                String cookie = cookieHeader(cookies, current);
                if (cookie.length() > 0) connection.setRequestProperty("Cookie", cookie);

                int status = connection.getResponseCode();
                cookies.put(uri(current), normalizeSetCookieDomains(current, connection.getHeaderFields()));
                if (status >= 200 && status < 300) {
                    gateways.put(origin(entry), cookies);
                    return;
                }
                if (status >= 300 && status < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("FN Connect 网关未返回跳转地址");
                    URL next = new URL(current, location);
                    // The gateway's routing redirect is to itself. Never follow it to a directory
                    // page or another origin, and never send music credentials in this exchange.
                    if (!origin(entry).equals(origin(next))) {
                        throw new IOException("FN Connect 网关跳转到其他站点");
                    }
                    current = next;
                    continue;
                }
                throw new IOException("FN Connect 网关返回 HTTP " + status);
            } finally {
                // Closing a response also releases the socket on Android 4.
                try {
                    InputStream stream = connection.getInputStream();
                    if (stream != null) stream.close();
                } catch (IOException ignored) { }
                connection.disconnect();
            }
        }
        throw new IOException("FN Connect 网关跳转次数过多");
    }

    synchronized String cookieHeader(URL url) throws IOException {
        CookieManager cookies = gateways.get(origin(url));
        return cookies == null ? "" : cookieHeader(cookies, url);
    }

    static String directoryReferer(URL url) {
        if (!"https".equalsIgnoreCase(url.getProtocol())) return "";
        String host = url.getHost().toLowerCase(Locale.US);
        for (int i = 0; i < OFFICIAL_DOMAINS.length; i++) {
            String domain = OFFICIAL_DOMAINS[i];
            if (host.endsWith("." + domain)) return "https://" + domain + "/";
        }
        return "";
    }

    static String directoryReferer(URL url, String fnId) {
        String base = directoryReferer(url);
        if (base.length() == 0) return "";
        String cleanFnId = fnId == null ? "" : fnId.trim().toLowerCase(Locale.US);
        if (cleanFnId.matches("[a-z][a-z0-9-]{5,29}")) {
            return base + cleanFnId + "/music/";
        }
        return base;
    }

    /**
     * Java's HttpCookie.domainMatches follows RFC 2965 and rejects RFC 6265 Domain attributes
     * that omit a leading dot (such as Domain=fnos.net from relay.fnos.net). Normalize valid
     * parent-domain attributes so ACCEPT_ORIGINAL_SERVER retains the gateway routing cookie.
     */
    static Map<String, List<String>> normalizeSetCookieDomains(URL url, Map<String, List<String>> headers) {
        if (headers == null || headers.isEmpty()) return headers;
        String host = url.getHost().toLowerCase(Locale.US);
        Map<String, List<String>> normalized = new HashMap<String, List<String>>();
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            String key = entry.getKey();
            List<String> values = entry.getValue();
            if (key != null && ("Set-Cookie".equalsIgnoreCase(key) || "Set-Cookie2".equalsIgnoreCase(key))
                    && values != null) {
                List<String> updated = new ArrayList<String>(values.size());
                for (int i = 0; i < values.size(); i++) {
                    updated.add(normalizeCookieDomainAttribute(values.get(i), host));
                }
                normalized.put(key, updated);
            } else {
                normalized.put(key, values);
            }
        }
        return normalized;
    }

    private static String normalizeCookieDomainAttribute(String setCookie, String host) {
        if (setCookie == null) return null;
        String[] parts = setCookie.split(";");
        StringBuilder rebuilt = new StringBuilder(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            String attribute = parts[i].trim();
            int eq = attribute.indexOf('=');
            if (eq > 0 && "domain".equalsIgnoreCase(attribute.substring(0, eq).trim())) {
                String domain = attribute.substring(eq + 1).trim().toLowerCase(Locale.US);
                if (!domain.startsWith(".") && domain.indexOf('.') > 0
                        && !domain.equals(host) && host.endsWith("." + domain)) {
                    rebuilt.append("; Domain=.").append(domain);
                    continue;
                }
            }
            rebuilt.append("; ").append(attribute);
        }
        return rebuilt.toString();
    }

    private static String refererOrigin(String referer) {
        if (referer == null || referer.length() == 0) return "";
        try {
            URL parsed = new URL(referer);
            int port = parsed.getPort();
            return parsed.getProtocol().toLowerCase(Locale.US) + "://"
                    + parsed.getHost().toLowerCase(Locale.US)
                    + (port < 0 || port == parsed.getDefaultPort() ? "" : ":" + port);
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String cookieHeader(CookieManager cookies, URL url) throws IOException {
        Map<String, List<String>> headers = cookies.get(uri(url),
                new HashMap<String, List<String>>());
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            if (!"Cookie".equalsIgnoreCase(header.getKey())) continue;
            for (String value : header.getValue()) {
                if (result.length() > 0) result.append("; ");
                result.append(value);
            }
        }
        return result.toString();
    }

    private static String origin(URL url) {
        int port = url.getPort() < 0 ? url.getDefaultPort() : url.getPort();
        return url.getProtocol().toLowerCase(Locale.US) + "://"
                + url.getHost().toLowerCase(Locale.US) + ":" + port;
    }

    private static URI uri(URL url) throws IOException {
        try { return url.toURI(); }
        catch (Exception error) { throw new IOException("FN Connect 网关地址格式错误", error); }
    }
}
