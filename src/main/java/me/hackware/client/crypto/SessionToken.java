package me.hackware.client.crypto;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.metadata.CustomValue;

/**
 * Holds the client-side session token state.
 * Forwards tick() calls to the loader's Heartbeat thread via reflection.
 */
public final class SessionToken {

	private static volatile String clientSeed;
	private static volatile Method heartbeatTickMethod;
	private static volatile boolean tickResolved;

	private SessionToken() {}

	/**
	 * Initialize by reading the tattooed session data from fabric.mod.json.
	 * Must be called during client initialization.
	 */
	public static void initialize() {
		try {
			CustomValue hackware = FabricLoader.getInstance()
				.getModContainer("hackware").orElseThrow()
				.getMetadata().getCustomValue("hackware");
			String sessionB64 = hackware.getAsObject().get("session").getAsString();
			String sessionJson = new String(Base64.getDecoder().decode(sessionB64), StandardCharsets.UTF_8);
			JsonObject session = JsonParser.parseString(sessionJson).getAsJsonObject();
			if (session.has("clientSeed") && !session.get("clientSeed").isJsonNull()) {
				clientSeed = session.get("clientSeed").getAsString();
			}
		} catch (Exception e) {
			clientSeed = null;
		}
	}

	/**
	 * Called by the loader via reflection to set the client seed directly.
	 */
	public static void setClientSeed(String seed) {
		clientSeed = seed;
	}

	/**
	 * Called by the loader via reflection to retrieve the client seed.
	 */
	public static String getClientSeed() {
		return clientSeed;
	}

	/**
	 * Increment the loader's heartbeat tick counter via cached reflection.
	 * Called every game tick from the client tick handler.
	 */
	public static void tick() {
		if (!tickResolved) {
			try {
				Class<?> heartbeatClass = Class.forName("me.hackware.loader.crypto.Heartbeat");
				heartbeatTickMethod = heartbeatClass.getMethod("tick");
				tickResolved = true;
			} catch (Exception e) {
				tickResolved = true; // don't retry
				return;
			}
		}
		Method m = heartbeatTickMethod;
		if (m != null) {
			try {
				m.invoke(null);
			} catch (Exception ignored) {}
		}
	}
}
