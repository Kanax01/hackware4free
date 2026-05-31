package me.hackware.api.network;

import me.hackware.client.BuildConstants;
import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ViaFabricInfo {

	private static final String[] VIA_MOD_IDS = {"viafabricplus", "viafabric", "viaversion"};
	private static final String[] VIA_IMPL_CLASSES = {
		"com.viaversion.viafabricplus.api.ViaFabricPlus",
		"de.florianmichael.viafabricplus.ViaFabricPlus"
	};
	private static final String[] VIA_TRANSLATOR_CLASSES = {
		"com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator",
		"de.florianmichael.viafabricplus.protocoltranslator.ProtocolTranslator"
	};
	private static final Pattern VERSION_PATTERN = Pattern.compile("\\d+(?:\\.\\d+){0,2}");

	private static volatile boolean initialized;
	private static volatile boolean viaLoaded;
	private static Method viaGetImplMethod;
	private static Method viaGetTargetVersionMethod;
	private static Method protocolTranslatorGetTargetVersionMethod;
	private static Method protocolVersionGetNameMethod;

	private ViaFabricInfo() {
	}

	public static boolean isPresent() {
		ensureInitialized();
		return viaLoaded;
	}

	public static boolean isTranslating() {
		String versionName = getTargetVersionName();
		if (versionName.isEmpty()) {
			return false;
		}

		VersionRange targetRange = parseVersionRange(versionName);
		Version currentVersion = parseVersion(BuildConstants.MINECRAFT_VERSION);
		if (targetRange == null || currentVersion == null) {
			return !BuildConstants.MINECRAFT_VERSION.equals(versionName);
		}

		return !targetRange.contains(currentVersion);
	}

	public static boolean isTargetVersionAtMost(int major, int minor, int patch) {
		return isVersionAtMost(getTargetVersionName(), major, minor, patch);
	}

	public static boolean isVersionAtMost(String versionName, int major, int minor, int patch) {
		VersionRange targetRange = parseVersionRange(versionName);
		if (targetRange == null) {
			return false;
		}

		return targetRange.min().compareTo(new Version(major, minor, patch)) <= 0;
	}

	public static String getTargetVersionDisplay() {
		String versionName = getTargetVersionName();
		return versionName.isEmpty() ? "" : "Via: " + versionName;
	}

	public static String getTargetVersionName() {
		ensureInitialized();
		if (!viaLoaded) {
			return "";
		}

		Object version = invokeTargetVersion();
		if (version == null) {
			return "";
		}

		return extractVersionName(version);
	}

	private static Object invokeTargetVersion() {
		try {
			if (viaGetImplMethod != null && viaGetTargetVersionMethod != null) {
				Object impl = viaGetImplMethod.invoke(null);
				if (impl != null) {
					return viaGetTargetVersionMethod.invoke(impl);
				}
			}
			if (protocolTranslatorGetTargetVersionMethod != null) {
				return protocolTranslatorGetTargetVersionMethod.invoke(null);
			}
		} catch (ReflectiveOperationException ignored) {
		}
		return null;
	}

	private static String extractVersionName(Object version) {
		try {
			Method getName = protocolVersionGetNameMethod;
			if (getName == null) {
				getName = version.getClass().getMethod("getName");
				protocolVersionGetNameMethod = getName;
			}
			Object result = getName.invoke(version);
			return result instanceof String name ? name : "";
		} catch (ReflectiveOperationException ignored) {
			return "";
		}
	}

	private static void ensureInitialized() {
		if (initialized) {
			return;
		}
		synchronized (ViaFabricInfo.class) {
			if (initialized) {
				return;
			}

			viaLoaded = isViaLoaded();
			if (viaLoaded) {
				resolveViaApi();
				resolveTranslatorApi();
			}

			initialized = true;
		}
	}

	private static boolean isViaLoaded() {
		FabricLoader loader = FabricLoader.getInstance();
		for (String modId : VIA_MOD_IDS) {
			if (loader.isModLoaded(modId)) {
				return true;
			}
		}
		return false;
	}

	private static void resolveViaApi() {
		for (String className : VIA_IMPL_CLASSES) {
			try {
				Class<?> viaClass = Class.forName(className);
				Method getImpl = viaClass.getMethod("getImpl");
				Object impl = getImpl.invoke(null);
				if (impl == null) {
					continue;
				}

				Method getTargetVersion = impl.getClass().getMethod("getTargetVersion");
				viaGetImplMethod = getImpl;
				viaGetTargetVersionMethod = getTargetVersion;
				return;
			} catch (ReflectiveOperationException ignored) {
			}
		}
	}

	private static void resolveTranslatorApi() {
		for (String className : VIA_TRANSLATOR_CLASSES) {
			try {
				Class<?> translatorClass = Class.forName(className);
				protocolTranslatorGetTargetVersionMethod = translatorClass.getMethod("getTargetVersion");
				return;
			} catch (ReflectiveOperationException ignored) {
			}
		}
	}

	private static VersionRange parseVersionRange(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}

		Matcher matcher = VERSION_PATTERN.matcher(value);
		List<Version> versions = new ArrayList<>();
		while (matcher.find()) {
			Version version = parseVersion(matcher.group());
			if (version != null) {
				versions.add(version);
			}
		}

		if (versions.isEmpty()) {
			return null;
		}

		Version min = versions.getFirst();
		Version max = versions.getLast();
		if (min.compareTo(max) > 0) {
			Version swap = min;
			min = max;
			max = swap;
		}

		return new VersionRange(min, max);
	}

	private static Version parseVersion(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}

		String[] parts = value.trim().split("\\.");
		try {
			int major = parts.length > 0 ? Integer.parseInt(parts[0]) : 0;
			int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
			int patch = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
			return new Version(major, minor, patch);
		} catch (NumberFormatException ignored) {
			return null;
		}
	}

	private record Version(int major, int minor, int patch) implements Comparable<Version> {
		@Override
		public int compareTo(Version other) {
			if (major != other.major) {
				return Integer.compare(major, other.major);
			}
			if (minor != other.minor) {
				return Integer.compare(minor, other.minor);
			}
			return Integer.compare(patch, other.patch);
		}
	}

	private record VersionRange(Version min, Version max) {
		private boolean contains(Version version) {
			return min.compareTo(version) <= 0 && max.compareTo(version) >= 0;
		}
	}
}
