package me.hackware.client.screen.clickgui.hud.elements;

import me.hackware.api.network.ViaFabricInfo;
import me.hackware.api.util.EnchantUtil;
import me.hackware.api.util.ServerTPSUtils;
import me.hackware.client.BuildConstants;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;

import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.level.GameType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class TemplateTextHud extends TextHudElement {



    private static final Map<String, SmoothSample> SMOOTH_VALUES = new ConcurrentHashMap<>();
    private static final String DEFAULT_SMOOTH_KEY = "__default_smooth";
    private static final String CENSORED = "***";
    private static boolean censorCoords = false;

    private static final String TEMPLATE_SUFFIX = ".template";
    private static final String COLOR_SUFFIX = ".textColor";

    private String template;
    private int textColor = 0xFFFFFFFF;

    public TemplateTextHud(String id, int defaultX, int defaultY, String defaultTemplate) {
        super(id, defaultX, defaultY);
        String key = "hud." + id + TEMPLATE_SUFFIX;
        Object saved = ConfigManager.get().getHudSetting(key, null);
        if (saved instanceof String value) {
            this.template = value;
        } else {
            // No persisted template yet (e.g. element was just created from a preset).
            // Persist the default immediately so it survives a relaunch even if the
            // user never opens Properties to edit it.
            this.template = defaultTemplate;
            ConfigManager.get().setHudSetting(key, defaultTemplate);
            ConfigManager.get().saveHudSettings();
        }
        Object savedColor = ConfigManager.get().getHudSetting("hud." + id + COLOR_SUFFIX, null);
        if (savedColor instanceof String color && !color.isEmpty()) {
            try {
                this.textColor = 0xFF000000 | Integer.parseInt(color, 16);
            } catch (NumberFormatException ignored) {}
        }
    }

    public String getTemplate() {
        return template;
    }

    public void setTemplate(String template) {
        this.template = template;
        ConfigManager.get().setHudSetting("hud." + id + TEMPLATE_SUFFIX, template);
        ConfigManager.get().saveHudSettings();
    }

    public int getTextColor() {
        return textColor;
    }

    public void setTextColor(int color) {
        this.textColor = color;
        ConfigManager.get().setHudSetting("hud." + id + COLOR_SUFFIX, String.format("%06X", color & 0x00FFFFFF));
        ConfigManager.get().saveHudSettings();
    }

    @Override
    protected String buildText() {
        return evaluateTemplate(template);
    }

    @Override
    protected int getColor() {
        return textColor;
    }

    protected String evaluateTemplate(String rawTemplate) {
        return evaluate(rawTemplate, !areConditionsMet());
    }

    /**
     * Evaluate a template string, resolving all placeholders, variables, and function calls.
     * Can be called from outside TemplateTextHud (e.g. PotionTimersHud title).
     */
    public static String evaluate(String rawTemplate, boolean censor) {
        Minecraft mc = Minecraft.getInstance();
        ServerTPSUtils serverInfo = ServerTPSUtils.get();
        int ping = serverInfo.getPing();
        double tps = serverInfo.getTps();
        int fps = Minecraft.getInstance().getFps();

        String resolved = rawTemplate;
        resolved = resolvePlaceholder(resolved, "{ping}", ping >= 0 ? Integer.toString(ping) : null);
        resolved = resolvePlaceholder(resolved, "{tps}", tps > 0 ? String.format(Locale.ROOT, "%.2f", tps) : null);
        resolved = resolvePlaceholder(resolved, "{fps}", fps > 0 ? Integer.toString(fps) : null);
        resolved = resolvePlaceholder(resolved, "{client.version}", BuildConstants.MOD_VERSION);
        resolved = resolvePlaceholder(resolved, "{client.commit}", BuildConstants.GIT_HASH);

        // Player-dependent placeholders
        String biome = null, direction = null, axis = null;
        String posX = null, posY = null, posZ = null, posDim = null;
        String oppX = null, oppY = null, oppZ = null, oppDim = null;
        // Dimension names are never censored
        if (mc.level != null) {
            ResourceKey<Level> dim = mc.level.dimension();
            if (dim == Level.OVERWORLD) { posDim = "Overworld"; oppDim = "Nether"; }
            else if (dim == Level.NETHER) { posDim = "Nether"; oppDim = "Overworld"; }
            else { posDim = "The End"; }
        }
        if (censor) {
            posX = CENSORED; posY = CENSORED; posZ = CENSORED;
            oppX = CENSORED; oppY = CENSORED; oppZ = CENSORED;
        } else if (mc.player != null && mc.level != null) {
            // Biome
            BlockPos pos = mc.player.blockPosition();
            biome = mc.level.getBiome(pos).unwrapKey()
                    .map(key -> formatBiomeName(key.identifier().getPath()))
                    .orElse(null);

            // Direction from yaw
            float yaw = Mth.wrapDegrees(mc.player.getYRot());
            direction = getCardinalDirection(yaw);
            axis = getAxisDirection(yaw);

            // Position
            double px = mc.player.getX();
            double py = mc.player.getY();
            double pz = mc.player.getZ();
            posX = Integer.toString((int) Math.floor(px));
            posY = Integer.toString((int) Math.floor(py));
            posZ = Integer.toString((int) Math.floor(pz));

            ResourceKey<Level> dim = mc.level.dimension();
            if (dim == Level.OVERWORLD) {
                oppX = Integer.toString((int) Math.floor(px / 8));
                oppY = Integer.toString((int) Math.floor(py));
                oppZ = Integer.toString((int) Math.floor(pz / 8));
            } else if (dim == Level.NETHER) {
                oppX = Integer.toString((int) Math.floor(px * 8));
                oppY = Integer.toString((int) Math.floor(py));
                oppZ = Integer.toString((int) Math.floor(pz * 8));
            }
        }
        resolved = resolvePlaceholder(resolved, "{player.biome}", biome);
        resolved = resolvePlaceholder(resolved, "{player.direction}", direction);
        resolved = resolvePlaceholder(resolved, "{player.axis}", axis);
        resolved = resolvePlaceholder(resolved, "{player.pos.x}", posX);
        resolved = resolvePlaceholder(resolved, "{player.pos.y}", posY);
        resolved = resolvePlaceholder(resolved, "{player.pos.z}", posZ);
        resolved = resolvePlaceholder(resolved, "{player.pos.dim}", posDim);
        resolved = resolvePlaceholder(resolved, "{player.oppositePos.x}", oppX);
        resolved = resolvePlaceholder(resolved, "{player.oppositePos.y}", oppY);
        resolved = resolvePlaceholder(resolved, "{player.oppositePos.z}", oppZ);
        resolved = resolvePlaceholder(resolved, "{player.oppositePos.dim}", oppDim);
        resolved = resolvePlaceholder(resolved, "{player.isFlying}", mc.player != null ? Boolean.toString(mc.player.getAbilities().flying || mc.player.isFallFlying()) : null);
        resolved = resolvePlaceholder(resolved, "{player.isGliding}", mc.player != null ? Boolean.toString(mc.player.isFallFlying()) : null);
        resolved = resolvePlaceholder(resolved, "{player.speed}", mc.player != null ? String.format(Locale.ROOT, "%.2f", getPlayerSpeed(mc)) : null);

        // ViaVersion target version (empty string if not loaded/not translating)
        String viaVer = ViaFabricInfo.isPresent() ? ViaFabricInfo.getTargetVersionName() : null;
        resolved = resolvePlaceholder(resolved, "{via.version}", viaVer != null && !viaVer.isEmpty() ? viaVer : null);

        // Resolve function calls like {func(args)} with balanced parentheses
        censorCoords = censor;
        try {
            resolved = resolveFunctionCalls(resolved);
        } finally {
            censorCoords = false;
        }


        return resolved;
    }

    private static String resolvePlaceholder(String text, String placeholder, String value) {
        if (!text.contains(placeholder)) return text;
        if (value != null) return text.replace(placeholder, value);
        return text.replace(placeholder, "???");
    }

    /**
     * Resolve an expression that may be a variable, function call, or arithmetic expression.
     */
    public static String resolveExpression(String expr) {
        if (expr == null) return null;
        ExprParser parser = new ExprParser(expr.trim());
        String result = parser.parse();
        return result;
    }

    /**
     * Scan text for { expression } blocks and evaluate them with the expression parser.
     * Supports arithmetic (+, -, *, /), function calls, variables, numbers, strings, and parens.
     */
    private static String resolveFunctionCalls(String text) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            if (text.charAt(i) == '{') {
                // Find matching }
                int j = i + 1;
                int depth = 0;
                while (j < text.length()) {
                    char c = text.charAt(j);
                    if (c == '{') depth++;
                    else if (c == '}') {
                        if (depth == 0) break;
                        depth--;
                    }
                    j++;
                }
                if (j < text.length()) {
                    String inner = text.substring(i + 1, j).trim();
                    if (!inner.isEmpty()) {
                        ExprParser parser = new ExprParser(inner);
                        String result = parser.parse();
                        if (result != null) {
                            sb.append(result);
                        } else {
                            sb.append("???");
                        }
                        i = j + 1;
                        continue;
                    }
                }
            }
            sb.append(text.charAt(i));
            i++;
        }
        return sb.toString();
    }

    /** Recursive descent expression parser supporting arithmetic, function calls, variables, and literals. */
    private static final class ExprParser {
        final String input;
        int pos;

        ExprParser(String input) { this.input = input; this.pos = 0; }

        void skipWS() { while (pos < input.length() && input.charAt(pos) == ' ') pos++; }

        String parse() {
            String val = parseAdditive();
            skipWS();
            return (pos >= input.length()) ? val : null;
        }

        String parseAdditive() {
            String left = parseMultiplicative();
            while (true) {
                skipWS();
                if (pos >= input.length()) break;
                char c = input.charAt(pos);
                if (c != '+' && c != '-') break;
                pos++;
                String right = parseMultiplicative();
                left = numericOp(left, right, c);
            }
            return left;
        }

        String parseMultiplicative() {
            String left = parseUnary();
            while (true) {
                skipWS();
                if (pos >= input.length()) break;
                char c = input.charAt(pos);
                if (c != '*' && c != '/') break;
                pos++;
                String right = parseUnary();
                left = numericOp(left, right, c);
            }
            return left;
        }

        String parseUnary() {
            skipWS();
            if (pos < input.length() && input.charAt(pos) == '-') {
                pos++;
                String val = parseUnary();
                if (val == null) return null;
                if (CENSORED.equals(val)) return CENSORED;
                try { return numStr(-Double.parseDouble(val)); }
                catch (NumberFormatException e) { return null; }
            }
            return parsePrimary();
        }

        String parsePrimary() {
            skipWS();
            if (pos >= input.length()) return null;
            char c = input.charAt(pos);
            if (c >= '0' && c <= '9' || c == '.') return parseNumber();
            if (c == '(') {
                pos++;
                String val = parseAdditive();
                skipWS();
                if (pos < input.length() && input.charAt(pos) == ')') pos++;
                return val;
            }
            if (c == '"') return parseString();
            if (Character.isLetter(c) || c == '_') return parseFuncOrVar();
            return null;
        }

        String parseNumber() {
            int start = pos;
            while (pos < input.length() && (Character.isDigit(input.charAt(pos)) || input.charAt(pos) == '.')) pos++;
            try { Double.parseDouble(input.substring(start, pos)); }
            catch (NumberFormatException e) { return null; }
            return input.substring(start, pos);
        }

        String parseString() {
            pos++; // skip opening "
            int start = pos;
            while (pos < input.length() && input.charAt(pos) != '"') pos++;
            String val = input.substring(start, pos);
            if (pos < input.length()) pos++; // skip closing "
            return val;
        }

        String parseFuncOrVar() {
            int start = pos;
            while (pos < input.length() && (Character.isLetterOrDigit(input.charAt(pos))
                    || input.charAt(pos) == '_' || input.charAt(pos) == '.')) pos++;
            String name = input.substring(start, pos);
            skipWS();
            if (pos < input.length() && input.charAt(pos) == '(') {
                pos++; // skip (
                List<String> args = parseFuncArgs();
                skipWS();
                if (pos < input.length() && input.charAt(pos) == ')') pos++;
                return dispatchFunction(name, args);
            }
            return resolveVariable(name);
        }

        List<String> parseFuncArgs() {
            List<String> args = new ArrayList<>();
            skipWS();
            if (pos < input.length() && input.charAt(pos) == ')') return args;
            args.add(parseArg());
            while (pos < input.length()) {
                skipWS();
                if (pos >= input.length() || input.charAt(pos) != ',') break;
                pos++; // skip comma
                args.add(parseArg());
            }
            return args;
        }

        String parseArg() {
            skipWS();
            if (pos < input.length() && input.charAt(pos) == '"') return parseString();
            return parseAdditive();
        }

        static String numericOp(String left, String right, char op) {
            if (CENSORED.equals(left) || CENSORED.equals(right)) return CENSORED;
            if (left == null || right == null) return null;
            try {
                double l = Double.parseDouble(left);
                double r = Double.parseDouble(right);
                double result = switch (op) {
                    case '+' -> l + r;
                    case '-' -> l - r;
                    case '*' -> l * r;
                    case '/' -> l / r;
                    default -> Double.NaN;
                };
                return numStr(result);
            } catch (NumberFormatException e) {
                return null;
            }
        }

        static String numStr(double d) {
            if (Double.isNaN(d) || Double.isInfinite(d)) return null;
            if (d == Math.floor(d) && Math.abs(d) < 1e15) return Long.toString((long) d);
            String s = String.format(Locale.ROOT, "%.10f", d);
            int dot = s.indexOf('.');
            if (dot >= 0) {
                int end = s.length();
                while (end > dot + 1 && s.charAt(end - 1) == '0') end--;
                if (s.charAt(end - 1) == '.') end--;
                s = s.substring(0, end);
            }
            return s;
        }
    }

    /** Dispatch a function call with already-resolved arguments. */
    private static String dispatchFunction(String name, List<String> args) {
        return switch (name) {
            case "comma" -> {
                if (args.isEmpty() || args.get(0) == null) yield null;
                String val = args.get(0);
                try {
                    yield String.format(Locale.US, "%,d", Long.parseLong(val));
                } catch (NumberFormatException e) {
                    try {
                        yield String.format(Locale.US, "%,.2f", Double.parseDouble(val));
                    } catch (NumberFormatException e2) {
                        yield val;
                    }
                }
            }
            case "floor" -> {
                if (args.isEmpty() || args.get(0) == null) yield null;
                try {
                    yield Long.toString((long) Math.floor(Double.parseDouble(args.get(0))));
                } catch (NumberFormatException e) {
                    yield args.get(0);
                }
            }
            case "ceil" -> {
                if (args.isEmpty() || args.get(0) == null) yield null;
                try {
                    yield Long.toString((long) Math.ceil(Double.parseDouble(args.get(0))));
                } catch (NumberFormatException e) {
                    yield args.get(0);
                }
            }
            case "round" -> {
                if (args.isEmpty() || args.get(0) == null) yield null;
                if (args.size() >= 2 && args.get(1) != null) {
                    try {
                        double v = Double.parseDouble(args.get(0));
                        int p = Integer.parseInt(args.get(1).trim());
                        yield String.format(Locale.ROOT, "%" + (p > 0 ? "." + p : "") + "f", v);
                    } catch (NumberFormatException e) {
                        yield args.get(0);
                    }
                }
                try {
                    yield Long.toString(Math.round(Double.parseDouble(args.get(0))));
                } catch (NumberFormatException e) {
                    yield args.get(0);
                }
            }
            case "smooth" -> {
                if (args.size() < 2 || args.size() > 3) yield null;
                String key, valueStr, windowStr;
                if (args.size() == 3) {
                    key = args.get(0);
                    valueStr = args.get(1);
                    windowStr = args.get(2);
                } else {
                    key = DEFAULT_SMOOTH_KEY;
                    valueStr = args.get(0);
                    windowStr = args.get(1);
                }
                if (valueStr == null || windowStr == null) yield null;
                try {
                    double input = Double.parseDouble(valueStr);
                    double window = Double.parseDouble(windowStr);
                    if (window <= 1) yield String.format(Locale.ROOT, "%.2f", input);
                    SmoothSample sample = SMOOTH_VALUES.computeIfAbsent(key, k -> new SmoothSample());
                    double smoothed = sample.update(input, window);
                    yield String.format(Locale.ROOT, "%.2f", smoothed);
                } catch (NumberFormatException e) {
                    yield null;
                }
            }
            case "player.total_item_durability_unbreaking" -> {
                yield args.isEmpty() || args.get(0) == null ? null : sumItemDurability(args.get(0), true);
            }
            case "player.total_item_damage_unbreaking" -> {
                yield args.isEmpty() || args.get(0) == null ? null : sumItemDurability(args.get(0), false);
            }
            case "format_time" -> {
                if (args.isEmpty() || args.get(0) == null) yield null;
                try {
                    long totalSec = (long) Double.parseDouble(args.get(0));
                    if (totalSec < 0) totalSec = 0;
                    long h = totalSec / 3600;
                    long m = (totalSec % 3600) / 60;
                    long s = totalSec % 60;
                    StringBuilder fmt = new StringBuilder();
                    if (h > 0) fmt.append(h).append("h ");
                    if (h > 0 || m > 0) fmt.append(m).append("m ");
                    fmt.append(s).append("s");
                    yield fmt.toString();
                } catch (NumberFormatException e) {
                    yield null;
                }
            }
            default -> args.isEmpty() ? null : args.get(0);
        };
    }

    /** Clear smooth caches (e.g. on world change). */
    public static void clearSmoothValues() {
        SMOOTH_VALUES.clear();
    }

    private static String sumItemDurability(String itemName, boolean remaining) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || itemName == null) return null;
        Identifier ident = itemName.contains(":")
                ? Identifier.parse(itemName)
                : Identifier.fromNamespaceAndPath("minecraft", itemName);
        Item targetItem = BuiltInRegistries.ITEM.getValue(ident);
        long total = 0;
        Inventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            total += calcItemDurability(inv.getItem(i), targetItem, remaining);
        }
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            total += calcItemDurability(mc.player.getItemBySlot(slot), targetItem, remaining);
        }
        total += calcItemDurability(mc.player.getOffhandItem(), targetItem, remaining);
        return Long.toString(total);
    }

    private static long calcItemDurability(ItemStack stack, Item targetItem, boolean remaining) {
        if (stack.isEmpty() || !stack.is(targetItem) || !stack.isDamageableItem()) return 0;
        int unbreaking = EnchantUtil.getLevel(stack, Enchantments.UNBREAKING);
        int value = remaining ? (stack.getMaxDamage() - stack.getDamageValue()) : stack.getMaxDamage();
        return (long) value * (unbreaking + 1);
    }

    public static String resolveVariable(String name) {
        Minecraft mc = Minecraft.getInstance();
        return switch (name) {
            case "ping" -> {
                int p = ServerTPSUtils.get().getPing();
                yield p >= 0 ? Integer.toString(p) : null;
            }
            case "tps" -> {
                double t = ServerTPSUtils.get().getTps();
                yield t > 0 ? String.format(Locale.ROOT, "%.2f", t) : null;
            }
            case "fps" -> {
                int f = Minecraft.getInstance().getFps();
                yield f > 0 ? Integer.toString(f) : null;
            }
            case "client.version" -> BuildConstants.MOD_VERSION;
            case "client.commit" -> BuildConstants.GIT_HASH;
            case "player.biome" -> {
                if (mc.player == null || mc.level == null) yield null;
                BlockPos pos = mc.player.blockPosition();
                yield mc.level.getBiome(pos).unwrapKey()
                        .map(key -> formatBiomeName(key.identifier().getPath()))
                        .orElse(null);
            }
            case "player.direction" -> {
                if (mc.player == null) yield null;
                yield getCardinalDirection(Mth.wrapDegrees(mc.player.getYRot()));
            }
            case "player.axis" -> {
                if (mc.player == null) yield null;
                yield getAxisDirection(Mth.wrapDegrees(mc.player.getYRot()));
            }
            case "player.pos.x" -> censorCoords ? CENSORED : (mc.player != null ? Integer.toString((int) Math.floor(mc.player.getX())) : null);
            case "player.pos.y" -> censorCoords ? CENSORED : (mc.player != null ? Integer.toString((int) Math.floor(mc.player.getY())) : null);
            case "player.pos.z" -> censorCoords ? CENSORED : (mc.player != null ? Integer.toString((int) Math.floor(mc.player.getZ())) : null);
            case "player.pos.dim" -> {
                if (mc.level == null) yield null;
                ResourceKey<Level> dim = mc.level.dimension();
                if (dim == Level.OVERWORLD) yield "Overworld";
                if (dim == Level.NETHER) yield "Nether";
                yield "The End";
            }
            case "player.oppositePos" -> {
                // Convenience: non-null when opposite-dimension coords are available
                if (mc.level == null) yield null;
                ResourceKey<Level> dim = mc.level.dimension();
                if (dim == Level.OVERWORLD) yield "Nether";
                if (dim == Level.NETHER) yield "Overworld";
                yield null;
            }
            case "player.oppositePos.x" -> {
                if (censorCoords) yield CENSORED;
                if (mc.player == null || mc.level == null) yield null;
                ResourceKey<Level> dim = mc.level.dimension();
                if (dim == Level.OVERWORLD) yield Integer.toString((int) Math.floor(mc.player.getX() / 8));
                if (dim == Level.NETHER) yield Integer.toString((int) Math.floor(mc.player.getX() * 8));
                yield null;
            }
            case "player.oppositePos.y" -> {
                if (censorCoords) yield CENSORED;
                if (mc.player == null || mc.level == null) yield null;
                ResourceKey<Level> dim = mc.level.dimension();
                if (dim == Level.OVERWORLD || dim == Level.NETHER)
                    yield Integer.toString((int) Math.floor(mc.player.getY()));
                yield null;
            }
            case "player.oppositePos.z" -> {
                if (censorCoords) yield CENSORED;
                if (mc.player == null || mc.level == null) yield null;
                ResourceKey<Level> dim = mc.level.dimension();
                if (dim == Level.OVERWORLD) yield Integer.toString((int) Math.floor(mc.player.getZ() / 8));
                if (dim == Level.NETHER) yield Integer.toString((int) Math.floor(mc.player.getZ() * 8));
                yield null;
            }
            case "player.oppositePos.dim" -> {
                if (mc.level == null) yield null;
                ResourceKey<Level> dim = mc.level.dimension();
                if (dim == Level.OVERWORLD) yield "Nether";
                if (dim == Level.NETHER) yield "Overworld";
                yield null;
            }
            case "player.isFlying" -> mc.player != null ? Boolean.toString(mc.player.getAbilities().flying || mc.player.isFallFlying()) : null;
            case "player.isGliding" -> mc.player != null ? Boolean.toString(mc.player.isFallFlying()) : null;
            case "player.gamemode" -> {
                if (mc.player == null || mc.getConnection() == null) yield null;
                PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
                if (info == null) yield null;
                GameType gm = info.getGameMode();
                yield gm != null ? gm.getName() : null;
            }
            case "player.speed" -> mc.player != null ? String.format(Locale.ROOT, "%.2f", getPlayerSpeed(mc)) : null;
            case "via.enabled" -> Boolean.toString(ViaFabricInfo.isPresent() && ViaFabricInfo.isTranslating());
            case "via.version" -> {
                String v = ViaFabricInfo.isPresent() ? ViaFabricInfo.getTargetVersionName() : null;
                yield v != null && !v.isEmpty() ? v : null;
            }
            default -> null;
        };
    }

    private static double getPlayerSpeed(Minecraft mc) {
        if (mc.player == null) return 0.0;
        double dx = mc.player.getX() - mc.player.xOld;
        double dz = mc.player.getZ() - mc.player.zOld;
        return Math.sqrt(dx * dx + dz * dz) * 20.0;
    }

    private static String formatBiomeName(String path) {
        StringBuilder sb = new StringBuilder();
        for (String part : path.split("_")) {
            if (!part.isEmpty()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(Character.toUpperCase(part.charAt(0)));
                if (part.length() > 1) sb.append(part.substring(1));
            }
        }
        return sb.toString();
    }

    private static String getCardinalDirection(float yaw) {
        // Normalize yaw to 0-360
        float normalized = ((yaw % 360) + 360) % 360;
        // 8 directions, each 45 degrees
        int index = (int) ((normalized + 22.5f) / 45.0f) % 8;
        return switch (index) {
            case 0 -> "South";
            case 1 -> "South West";
            case 2 -> "West";
            case 3 -> "North West";
            case 4 -> "North";
            case 5 -> "North East";
            case 6 -> "East";
            case 7 -> "South East";
            default -> "South";
        };
    }

    private static String getAxisDirection(float yaw) {
        float normalized = ((yaw % 360) + 360) % 360;
        int index = (int) ((normalized + 22.5f) / 45.0f) % 8;
        return switch (index) {
            case 0 -> "Z+";
            case 1 -> "X- Z+";
            case 2 -> "X-";
            case 3 -> "X- Z-";
            case 4 -> "Z-";
            case 5 -> "X+ Z-";
            case 6 -> "X+";
            case 7 -> "X+ Z+";
            default -> "Z+";
        };
    }

    private static class SmoothSample {
        private final ArrayDeque<Double> samples = new ArrayDeque<>();
        private double sum;
        private int lastWindow;

        public double update(double input, double windowSamples) {
            int window = (int) windowSamples;
            if (window < lastWindow) {
                while (samples.size() > window) {
                    sum -= samples.pollFirst();
                }
            }
            lastWindow = window;
            samples.addLast(input);
            sum += input;
            if (samples.size() > window) {
                sum -= samples.pollFirst();
            }
            return sum / samples.size();
        }
    }
}
