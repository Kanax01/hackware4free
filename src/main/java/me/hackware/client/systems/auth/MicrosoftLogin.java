package me.hackware.client.systems.auth;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import me.hackware.client.HackwareClient;

/**
 * Handles Microsoft OAuth login flow for Minecraft authentication.
 * Ported from Meteor Client's MicrosoftLogin implementation.
 * <p>
 * Flow: OAuth code → MS access token → XBL token → XSTS token → MC token → profile.
 */
public class MicrosoftLogin {
    private MicrosoftLogin() {}

    public static class LoginData {
        public String mcToken;
        public String newRefreshToken;
        public String uuid, username;

        public LoginData() {}

        public LoginData(String mcToken, String newRefreshToken, String uuid, String username) {
            this.mcToken = mcToken;
            this.newRefreshToken = newRefreshToken;
            this.uuid = uuid;
            this.username = username;
        }

        public boolean isGood() {
            return mcToken != null;
        }
    }

    private static final String CLIENT_ID = "4673b348-3efa-4f6a-bbb6-34e141cdc638";
    private static final int PORT = 9675;
    private static final Gson GSON = new Gson();
    private static final HttpClient HTTP_CLIENT = HttpClient.newHttpClient();

    private static volatile HttpServer server;
    private static volatile Consumer<String> callback;

    /**
     * Starts the login flow: opens the browser for Microsoft OAuth and
     * calls the callback with the refresh token once the user completes login.
     */
    public static void getRefreshToken(Consumer<String> callback) {
        MicrosoftLogin.callback = callback;

        startServer();
        String url = "https://login.live.com/oauth20_authorize.srf"
            + "?client_id=" + CLIENT_ID
            + "&response_type=code"
            + "&redirect_uri=http://127.0.0.1:" + PORT
            + "&scope=XboxLive.signin%20offline_access"
            + "&prompt=select_account";

        net.minecraft.util.Util.getPlatform().openUri(url);
    }

    /**
     * Exchanges a refresh token for a full Minecraft login (XBL → XSTS → MC → profile).
     *
     * @param refreshToken The Microsoft OAuth refresh token
     * @return LoginData containing MC access token, new refresh token, UUID, and username
     */
    public static LoginData login(String refreshToken) {
        // Refresh access token
        AuthTokenResponse res = postForm(
            "https://login.live.com/oauth20_token.srf",
            "client_id=" + CLIENT_ID
                + "&refresh_token=" + refreshToken
                + "&grant_type=refresh_token"
                + "&redirect_uri=http://127.0.0.1:" + PORT,
            AuthTokenResponse.class
        );

        if (res == null) return new LoginData();

        String accessToken = res.access_token;
        refreshToken = res.refresh_token;

        // XBL
        XblXstsResponse xblRes = postJson(
            "https://user.auth.xboxlive.com/user/authenticate",
            "{\"Properties\":{\"AuthMethod\":\"RPS\",\"SiteName\":\"user.auth.xboxlive.com\",\"RpsTicket\":\"d="
                + accessToken
                + "\"},\"RelyingParty\":\"http://auth.xboxlive.com\",\"TokenType\":\"JWT\"}",
            XblXstsResponse.class
        );

        if (xblRes == null) return new LoginData();

        // XSTS
        XblXstsResponse xstsRes = postJson(
            "https://xsts.auth.xboxlive.com/xsts/authorize",
            "{\"Properties\":{\"SandboxId\":\"RETAIL\",\"UserTokens\":[\"" + xblRes.Token
                + "\"]},\"RelyingParty\":\"rp://api.minecraftservices.com/\",\"TokenType\":\"JWT\"}",
            XblXstsResponse.class
        );

        if (xstsRes == null) return new LoginData();

        // Minecraft
        McResponse mcRes = postJson(
            "https://api.minecraftservices.com/authentication/login_with_xbox",
            "{\"identityToken\":\"XBL3.0 x=" + xblRes.DisplayClaims.xui[0].uhs + ";" + xstsRes.Token + "\"}",
            McResponse.class
        );

        if (mcRes == null) return new LoginData();

        // Check game ownership
        GameOwnershipResponse gameOwnershipRes = getWithBearer(
            "https://api.minecraftservices.com/entitlements/mcstore",
            mcRes.access_token,
            GameOwnershipResponse.class
        );

        if (gameOwnershipRes == null || !gameOwnershipRes.hasGameOwnership()) return new LoginData();

        // Profile
        ProfileResponse profileRes = getWithBearer(
            "https://api.minecraftservices.com/minecraft/profile",
            mcRes.access_token,
            ProfileResponse.class
        );

        if (profileRes == null) return new LoginData();

        return new LoginData(mcRes.access_token, refreshToken, profileRes.id, profileRes.name);
    }

    // ─── HTTP helpers ───

    private static <T> T postForm(String url, String formBody, Class<T> responseType) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(formBody))
                .build();

            HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return null;
            return GSON.fromJson(response.body(), responseType);
        } catch (Exception e) {
            HackwareClient.LOGGER.error("HTTP POST form failed: {}", url, e);
            return null;
        }
    }

    private static <T> T postJson(String url, String jsonBody, Class<T> responseType) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();

            HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return null;
            return GSON.fromJson(response.body(), responseType);
        } catch (Exception e) {
            HackwareClient.LOGGER.error("HTTP POST JSON failed: {}", url, e);
            return null;
        }
    }

    private static <T> T getWithBearer(String url, String token, Class<T> responseType) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();

            HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return null;
            return GSON.fromJson(response.body(), responseType);
        } catch (Exception e) {
            HackwareClient.LOGGER.error("HTTP GET bearer failed: {}", url, e);
            return null;
        }
    }

    // ─── Local HTTP server ───

    private static void startServer() {
        if (server != null) return;

        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
            server.createContext("/", MicrosoftLogin::handleRequest);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.start();
        } catch (IOException e) {
            HackwareClient.LOGGER.error("Error starting Microsoft login server", e);
            stopServer();
        }
    }

    public static void stopServer() {
        if (server == null) return;

        server.stop(0);
        server = null;
        callback = null;
    }

    private static void handleRequest(HttpExchange req) throws IOException {
        if (req.getRequestMethod().equals("GET")) {
            List<String[]> query = parseQuery(req.getRequestURI().getRawQuery());

            boolean ok = false;
            for (String[] pair : query) {
                if (pair[0].equals("code")) {
                    handleCode(pair[1]);
                    ok = true;
                    break;
                }
            }

            if (!ok) {
                writeText(req, "Cannot authenticate.");
                callback.accept(null);
            } else {
                writeText(req, "You may now close this page.");
            }
        }

        stopServer();
    }

    private static void handleCode(String code) {
        AuthTokenResponse res = postForm(
            "https://login.live.com/oauth20_token.srf",
            "client_id=" + CLIENT_ID
                + "&code=" + code
                + "&grant_type=authorization_code"
                + "&redirect_uri=http://127.0.0.1:" + PORT,
            AuthTokenResponse.class
        );

        if (res == null) callback.accept(null);
        else callback.accept(res.refresh_token);
    }

    private static void writeText(HttpExchange req, String text) throws IOException {
        byte[] responseBody = text.getBytes(StandardCharsets.UTF_8);
        req.sendResponseHeaders(200, responseBody.length);
        try (var out = req.getResponseBody()) {
            out.write(responseBody);
        }
    }

    // ─── URL query parsing (ported from Meteor) ───

    private static List<String[]> parseQuery(String string) {
        List<String[]> query = new ArrayList<>();
        if (string == null || string.isEmpty()) return query;

        char[] buf = string.toCharArray();
        int i = 0;
        while (i < buf.length) {
            StringBuilder name = new StringBuilder();
            StringBuilder value = new StringBuilder();

            for (; i < buf.length; i++) {
                if (buf[i] == '&' || buf[i] == ';' || buf[i] == '=') break;
                else name.append(buf[i]);
            }

            if (i < buf.length) {
                char ch = buf[i];
                i += 1;

                if (ch == '=') {
                    for (; i < buf.length; i++) {
                        if (buf[i] == '&' || buf[i] == ';') {
                            i += 1;
                            break;
                        } else value.append(buf[i]);
                    }
                }
            }

            if (!name.isEmpty()) {
                query.add(new String[]{urlDecode(name.toString()), urlDecode(value.toString())});
            }
        }

        return query;
    }

    private static String urlDecode(String s) {
        if (s == null) return null;

        final ByteBuffer bb = ByteBuffer.allocate(s.length());
        final CharBuffer cb = CharBuffer.wrap(s);
        while (cb.hasRemaining()) {
            final char c = cb.get();
            if (c == '%' && cb.remaining() >= 2) {
                final char uc = cb.get();
                final char lc = cb.get();
                final int u = Character.digit(uc, 16);
                final int l = Character.digit(lc, 16);
                if (u != -1 && l != -1) {
                    bb.put((byte) ((u << 4) + l));
                } else {
                    bb.put((byte) '%');
                    bb.put((byte) uc);
                    bb.put((byte) lc);
                }
            } else if (c == '+') {
                bb.put((byte) ' ');
            } else {
                bb.put((byte) c);
            }
        }
        bb.flip();
        return StandardCharsets.UTF_8.decode(bb).toString();
    }

    // ─── JSON response classes ───

    private static class AuthTokenResponse {
        public String access_token;
        public String refresh_token;
    }

    private static class XblXstsResponse {
        public String Token;
        public DisplayClaims DisplayClaims;

        private static class DisplayClaims {
            private Claim[] xui;

            private static class Claim {
                private String uhs;
            }
        }
    }

    private static class McResponse {
        public String access_token;
    }

    private static class GameOwnershipResponse {
        private Item[] items;

        private static class Item {
            private String name;
        }

        private boolean hasGameOwnership() {
            boolean hasProduct = false;
            boolean hasGame = false;

            for (Item item : items) {
                if (item.name.equals("product_minecraft")) hasProduct = true;
                else if (item.name.equals("game_minecraft")) hasGame = true;
            }

            return hasProduct && hasGame;
        }
    }

    private static class ProfileResponse {
        public String id;
        public String name;
    }
}
