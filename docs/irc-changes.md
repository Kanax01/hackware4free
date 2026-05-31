# IRC Changes Log

This document tracks IRC changes so the same edits can be applied to older codebases.

All changes are in `me/hackware/client/systems/modules/categories/client/IRC.java`.

---

## 1. Gate unknown payload printing behind `HACKWARE_IRC_DEBUG_PRINT_UNKNOWN`

**Problem:** Whenever the relay sends a payload the client doesn't recognize (non-object JSON, or an object whose `type` isn't in the known set), we unconditionally dump the raw JSON into chat. This is noisy in production.

**Fix:** Only print unknown payloads when the env var `HACKWARE_IRC_DEBUG_PRINT_UNKNOWN` is set to a truthy value (anything not null/blank/`0`/`false`).

### Helper

Add a small static helper near the other utility methods (it's a pure env-var read, no MC deps):

```java
private static boolean shouldPrintUnknownPayloads() {
    String v = System.getenv("HACKWARE_IRC_DEBUG_PRINT_UNKNOWN");
    return v != null && !v.isBlank()
        && !v.equalsIgnoreCase("0")
        && !v.equalsIgnoreCase("false");
}
```

### Edits in `displayIncoming(String payload)`

Replace the two `chatInfo(...toString())` fallbacks so they only fire when debug printing is enabled.

Before:
```java
if (!element.isJsonObject()) {
    chatInfo(element.toString());
    return;
}
...
chatInfo(obj.toString());   // trailing fallback after all known types
```

After:
```java
if (!element.isJsonObject()) {
    if (shouldPrintUnknownPayloads()) chatInfo(element.toString());
    return;
}
...
if (shouldPrintUnknownPayloads()) chatInfo(obj.toString());
```

---

## 2. User-Agent tracking via SSE `meta` events

**Protocol:** Every data event is now preceded by a `meta` SSE event of the form:

```
event: meta
data: {"userAgent":"...", "authoritativeSender": {"id": "...", "username": "..."}}

data: {...actual message...}
```

We want to:

1. Parse the `event:` line in the SSE stream (previously only `data:` was parsed).
2. When a `meta` event arrives, store its payload.
3. When the *next* (regular) data event arrives, attribute its meta to that message and update the per-peer user-agent map keyed by `authoritativeSender.id`.
4. If this is the first user-agent seen for that id, or it differs from the previously stored value, print `Username -> useragent` into chat.
5. Clear the pending meta after every dispatched event.

### State

Add at instance-field scope (near the other SSE state):

```java
// Per-peer user agents keyed by authoritativeSender.id (UUID string).
private static final Map<String, String> PEER_USER_AGENTS = new ConcurrentHashMap<>();

// Most-recently received meta event, consumed by the next data event in the same SSE stream.
private volatile String pendingMetaUserAgent;
private volatile String pendingMetaSenderId;
private volatile String pendingMetaSenderName;
```

Clear them in `disconnect()` (alongside other reset state):

```java
PEER_USER_AGENTS.clear();
pendingMetaUserAgent = null;
pendingMetaSenderId = null;
pendingMetaSenderName = null;
```

### SSE parser changes

In `runSse(...)`, the inner read loop currently only handles blank-line-terminated `data:` chunks. Add event-type tracking:

Before:
```java
String line;
StringBuilder data = new StringBuilder();
while (sseGeneration.get() == generation && (line = reader.readLine()) != null) {
    if (line.isEmpty()) {
        if (data.length() > 0) {
            String payload = data.toString().trim();
            data.setLength(0);
            if (!payload.isBlank()) displayIncoming(payload);
        }
        continue;
    }
    if (line.startsWith("data:")) {
        sawData = true;
        String chunk = line.substring(5).trim();
        data.append(chunk);
        totalInBytes += chunk.getBytes(StandardCharsets.UTF_8).length;
    }
}
```

After:
```java
String line;
StringBuilder data = new StringBuilder();
String eventType = null;
while (sseGeneration.get() == generation && (line = reader.readLine()) != null) {
    if (line.isEmpty()) {
        if (data.length() > 0) {
            String payload = data.toString().trim();
            data.setLength(0);
            String et = eventType;
            eventType = null;
            if (!payload.isBlank()) dispatchSseEvent(et, payload);
        } else {
            eventType = null;
        }
        continue;
    }
    if (line.startsWith("event:")) {
        eventType = line.substring(6).trim();
        continue;
    }
    if (line.startsWith("data:")) {
        sawData = true;
        String chunk = line.substring(5).trim();
        data.append(chunk);
        totalInBytes += chunk.getBytes(StandardCharsets.UTF_8).length;
    }
}
```

### New dispatch helper

`displayIncoming(...)` stays focused on rendering real data messages. A new
`dispatchSseEvent(String, String)` decides whether the payload is a meta event or a regular data event:

```java
private void dispatchSseEvent(String eventType, String payload) {
    if ("meta".equals(eventType)) {
        handleMetaPayload(payload);
        return;
    }
    try {
        displayIncoming(payload);
    } finally {
        consumePendingMeta();
    }
}

private void handleMetaPayload(String payload) {
    try {
        JsonElement element = JsonParser.parseString(payload);
        if (!element.isJsonObject()) return;
        JsonObject obj = element.getAsJsonObject();

        String userAgent = obj.has("userAgent") && obj.get("userAgent").isJsonPrimitive()
            ? obj.get("userAgent").getAsString() : null;

        String senderId = null;
        String senderName = null;
        if (obj.has("authoritativeSender") && obj.get("authoritativeSender").isJsonObject()) {
            JsonObject sender = obj.getAsJsonObject("authoritativeSender");
            if (sender.has("id") && sender.get("id").isJsonPrimitive()) {
                senderId = sender.get("id").getAsString();
            }
            if (sender.has("username") && sender.get("username").isJsonPrimitive()) {
                senderName = sender.get("username").getAsString();
            }
        }

        pendingMetaUserAgent = userAgent;
        pendingMetaSenderId = senderId;
        pendingMetaSenderName = senderName;
    } catch (Exception ignored) {
    }
}

private void consumePendingMeta() {
    String senderId = pendingMetaSenderId;
    String userAgent = pendingMetaUserAgent;
    String senderName = pendingMetaSenderName;
    pendingMetaSenderId = null;
    pendingMetaUserAgent = null;
    pendingMetaSenderName = null;

    if (senderId == null || senderId.isBlank() || userAgent == null || userAgent.isBlank()) return;

    String previous = PEER_USER_AGENTS.put(senderId, userAgent);
    if (previous == null || !previous.equals(userAgent)) {
        String label = (senderName != null && !senderName.isBlank()) ? senderName : senderId;
        chatInfo(sanitizePlainText(label) + " -> " + sanitizePlainText(userAgent));
    }
}
```

### Behavior summary

- Meta events update only the pending state — no chat output.
- The next data event triggers normal rendering, then consumes the meta.
- A useragent print only happens on first-seen or change for a given sender id.
- If a data event arrives with no preceding meta, nothing breaks — pending fields are simply null and `consumePendingMeta` is a no-op.
- All state is cleared on disconnect.

---

## 3. Replace bundled IRC icon with remote brand icons

**Goal:** Instead of using one static IRC icon for every peer, show the icon of the peer's *client brand* — derived from the first slash-segment of its user agent (e.g. `Hackware/1.0+abc` → `hackware`). Icons are downloaded on demand from `http://auth.hackware.me/static/useragent/<brand>.png` (96×96 PNG). On 404 / load failure, no icon is rendered.

The bundled `assets/hackware/textures/gui/irc.png` is deleted; `IRC.IRC_LOGO` is removed.

### IRC.java additions / changes

Constants — replace `IRC_LOGO` with brand-icon metadata:

```java
public static final int IRC_ICON_SIZE = 8;                 // unchanged display size
public static final int BRAND_ICON_SOURCE_SIZE = 96;
private static final String BRAND_ICON_URL_TEMPLATE = "https://auth.hackware.me/static/useragent/%s.png";
```

State — add a name-keyed UA mirror, a brand-icon cache, and a tiny state class:

```java
private static final Map<String, String>     PEER_USER_AGENTS_BY_NAME = new ConcurrentHashMap<>();
private static final Map<String, BrandIcon>  BRAND_ICONS              = new ConcurrentHashMap<>();

private static final class BrandIcon {
    final Identifier identifier;
    volatile boolean ready;
    volatile boolean failed;
    BrandIcon(Identifier identifier) { this.identifier = identifier; }
}
```

Also clear `PEER_USER_AGENTS_BY_NAME` in `disconnect()` alongside `PEER_USER_AGENTS`.

### `consumePendingMeta` rewrite

We no longer print user-agent chat lines. Instead the method records UAs (by id + lowercase name) and kicks off the brand-icon download the first time we see a new UA for that player:

```java
private void consumePendingMeta() {
    String senderId   = pendingMetaSenderId;
    String userAgent  = pendingMetaUserAgent;
    String senderName = pendingMetaSenderName;
    pendingMetaSenderId   = null;
    pendingMetaUserAgent  = null;
    pendingMetaSenderName = null;

    if (userAgent == null || userAgent.isBlank()) return;

    if (senderId != null && !senderId.isBlank()) {
        PEER_USER_AGENTS.put(senderId, userAgent);
    }
    if (senderName != null && !senderName.isBlank()) {
        String prev = PEER_USER_AGENTS_BY_NAME.put(senderName.toLowerCase(Locale.ROOT), userAgent);
        if (prev == null || !prev.equals(userAgent)) {
            String brand = brandOfUserAgent(userAgent);
            if (brand != null) getOrLoadBrandIcon(brand);
        }
    }
}
```

### Brand / icon resolution API

New section in `IRC.java` (full implementation):

```java
private static String brandOfUserAgent(String userAgent) {
    if (userAgent == null || userAgent.isBlank()) return null;
    int slash = userAgent.indexOf('/');
    String first = slash < 0 ? userAgent : userAgent.substring(0, slash);
    first = first.trim().toLowerCase(Locale.ROOT);
    return first.isEmpty() ? null : first;
}

public static String getPeerUserAgent(String name) {
    if (name == null) return null;
    return PEER_USER_AGENTS_BY_NAME.get(name.toLowerCase(Locale.ROOT));
}

/** Returns the brand-icon Identifier for a player IGN, or null while loading / on failure. */
public static Identifier getBrandIcon(String name) {
    String userAgent = getPeerUserAgent(name);
    if (userAgent == null) return null;
    String brand = brandOfUserAgent(userAgent);
    if (brand == null) return null;
    BrandIcon icon = getOrLoadBrandIcon(brand);
    return (icon != null && icon.ready && !icon.failed) ? icon.identifier : null;
}

private static BrandIcon getOrLoadBrandIcon(String brand) {
    return BRAND_ICONS.computeIfAbsent(brand, IRC::startBrandIconLoad);
}

private static BrandIcon startBrandIconLoad(String brand) {
    Identifier id = Identifier.fromNamespaceAndPath("hackware",
            "dynamic/irc_brand/" + sanitizeBrandForIdentifier(brand));
    BrandIcon icon = new BrandIcon(id);
    Thread t = new Thread(() -> downloadBrandIcon(brand, icon), "IRC-BRAND-ICON");
    t.setDaemon(true);
    try { t.setPriority(Thread.MIN_PRIORITY); } catch (Throwable ignored) {}
    t.start();
    return icon;
}

private static String sanitizeBrandForIdentifier(String brand) {
    StringBuilder sb = new StringBuilder(brand.length());
    for (int i = 0; i < brand.length(); i++) {
        char c = brand.charAt(i);
        if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                || c == '_' || c == '-' || c == '.') sb.append(c);
        else sb.append('_');
    }
    return sb.length() == 0 ? "unknown" : sb.toString();
}

private static void downloadBrandIcon(String brand, BrandIcon icon) {
    HttpURLConnection conn = null;
    try {
        URL url = URI.create(String.format(BRAND_ICON_URL_TEMPLATE, brand)).toURL();
        conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(10_000);
        conn.setInstanceFollowRedirects(true);
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) { icon.failed = true; return; }

        byte[] data;
        try (InputStream is = conn.getInputStream()) { data = is.readAllBytes(); }
        if (data.length == 0) { icon.failed = true; return; }

        NativeImage image = NativeImage.read(new ByteArrayInputStream(data));
        mc.execute(() -> {
            try {
                mc.getTextureManager().register(icon.identifier,
                        new DynamicTexture(icon.identifier::toString, image));
                icon.ready = true;
            } catch (Throwable t) {
                icon.failed = true;
                try { image.close(); } catch (Throwable ignored) {}
            }
        });
    } catch (Exception e) {
        icon.failed = true;
    } finally {
        if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
    }
}
```

Required new imports in `IRC.java`:

```java
import java.io.ByteArrayInputStream;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.DynamicTexture;
```

### Renderer changes

All three call sites that previously blitted `IRC.IRC_LOGO` now:

1. Resolve the brand icon up front: `Identifier brandIcon = IRC.getBrandIcon(playerName);`
2. Skip drawing entirely (and skip width allocation) when it's `null`.
3. When drawing, use the 13-arg blit overload to downscale 96→8:

```java
graphics.blit(RenderPipelines.GUI_TEXTURED, brandIcon,
        x, y, 0f, 0f,
        IRC.IRC_ICON_SIZE, IRC.IRC_ICON_SIZE,
        IRC.BRAND_ICON_SOURCE_SIZE, IRC.BRAND_ICON_SOURCE_SIZE,
        IRC.BRAND_ICON_SOURCE_SIZE, IRC.BRAND_ICON_SOURCE_SIZE, -1);
```

Affected files:

- `client/systems/modules/categories/utility/Tablist.java`
  - `renderIrcInfo(...)`: blit + width gated on `IRC.getBrandIcon(entry.getProfile().name())`.
  - `updateIrcExtraWidth(...)`: only add `IRC_ICON_SIZE + IRC_GAP` per row when the brand icon resolves.
  - Add `import net.minecraft.resources.Identifier;`.

- `client/systems/modules/categories/render/Nametags.java`
  - Live player nametag: replace `boolean showIrcLogo = ircGroup.get() && ircShowLogo.get() && hasIrc;` with
    ```java
    Identifier ircBrandIcon = (ircGroup.get() && ircShowLogo.get() && hasIrc) ? IRC.getBrandIcon(name) : null;
    boolean showIrcLogo = ircBrandIcon != null;
    ```
    and blit `ircBrandIcon` (96→8) instead of `IRC.IRC_LOGO`.
  - Logout-spot nametag: same pattern with `entry.name`.

- `client/screen/clickgui/hud/elements/impl/VisualRangeHud.java`
  - Render block: wrap the blit in `if (brandIcon != null)`; skip the `cx += 4` / icon width when the icon is missing.
  - Width-calc block: `if (showIrcPresence && entry.hasIrc && IRC.getBrandIcon(entry.name) != null)`.
  - Add `import net.minecraft.resources.Identifier;`.

### Cleanup

- Delete the file `src/main/resources/assets/hackware/textures/gui/irc.png`.
- Delete the `IRC.IRC_LOGO` constant (any port-back code referencing it must be updated to use `IRC.getBrandIcon(...)` instead).
