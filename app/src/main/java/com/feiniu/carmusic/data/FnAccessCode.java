package com.feiniu.carmusic.data;

import android.util.Base64;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.Locale;

/** fnOS verifies the device access code separately from music and NAS credentials. */
final class FnAccessCode {
    private FnAccessCode() { }

    static final class Required extends ApiException {
        final String baseUrl;

        Required(String baseUrl) {
            super("此 NAS 已开启访问码，请填写飞牛访问码后再登录");
            this.baseUrl = baseUrl;
        }
    }

    static boolean isChallenge(String body) {
        String page = body.trim();
        if (page.startsWith("\uFEFF")) page = page.substring(1).trim();
        if (!page.startsWith("<")) return false;
        String lower = page.toLowerCase(Locale.US);
        return lower.contains("access_code_verify") || lower.contains("access-code")
                || lower.contains("accesscode") || lower.contains("访问码");
    }

    static String verify(String baseUrl, String fnId, String code, FnRelaySession relay)
            throws ApiException {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(new URL(baseUrl), "/access_code_verify");
            relay.prepare(url, fnId);
            connection = (HttpURLConnection) url.openConnection();
            TlsCompat.configure(connection);
            connection.setConnectTimeout(7000);
            connection.setReadTimeout(9000);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("X-Access-Source", "web");
            connection.setRequestProperty("X-Access-Code",
                    Base64.encodeToString(code.getBytes("UTF-8"), Base64.NO_WRAP));
            String routing = relay.cookieHeader(url);
            if (!routing.isEmpty()) connection.setRequestProperty("Cookie", routing);
            int status = connection.getResponseCode();
            if (status == 429) throw new ApiException("访问码尝试次数过多，请稍后再试", status);
            if (status == 400 || status == 401 || status == 403 || status == 404) {
                throw new ApiException("访问码验证失败，请检查访问码和 NAS 地址（HTTP " + status + "）", status);
            }
            if (status >= 300 && status < 400) {
                throw new ApiException("访问码验证发生跳转，请填写最终的 NAS 地址", status);
            }
            if (status < 200 || status >= 300) {
                throw new ApiException("访问码验证服务返回 HTTP " + status, status);
            }
            // Keep only newly issued NAS cookies. Routing cookies alone do not prove success.
            CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
            URI uri = URI.create(url.toString());
            cookies.put(uri, FnRelaySession.normalizeSetCookieDomains(url, connection.getHeaderFields()));
            StringBuilder grant = new StringBuilder();
            for (HttpCookie cookie : cookies.getCookieStore().get(uri)) {
                if (cookie.hasExpired() || "music-token".equalsIgnoreCase(cookie.getName())
                        || cookie.getSecure() && !"https".equals(url.getProtocol())
                        || !"/".equals(cookie.getPath()) || cookie.getValue() == null
                        || cookie.getValue().isEmpty()) continue;
                if (grant.length() > 0) grant.append("; ");
                grant.append(cookie.getName()).append('=').append(cookie.getValue());
            }
            if (grant.length() == 0) throw new ApiException("访问码验证未取得有效凭据，请检查访问码和 NAS 地址");
            return grant.toString();
        } catch (IOException error) {
            throw new ApiException("访问码验证失败：" + LoginDiagnostics.networkFailure(error));
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
