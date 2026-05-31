package me.hackware.api.font;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.Closeable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Custom TrueType / OpenType font renderer backed by AWT glyph atlases.
 * <p>
 * Layout uses per-glyph advance widths + left/top bearings so kerning and the
 * baseline match what AWT actually rasterised. All horizontal positions are
 * tracked in atlas-pixel units (multiplier × GUI scale) and projected back to
 * GUI space via a single {@code pose.scale(1/multiplier)} during the draw.
 */
public class FontRenderer implements Closeable {

    private static final Minecraft mc = Minecraft.getInstance();

    /** Buffered draw entries per atlas page, reused per frame. */
    private final Map<Identifier, ObjectList<DrawEntry>> glyphPages = new HashMap<>();
    private final ObjectList<GlyphMap> maps = new ObjectArrayList<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    private final float size;
    private final int charsPerPage;
    private final int padding;

    private Font[] fonts;
    private int multiplier;
    private int previousGameScale = -1;
    private int lineHeightPx;   // font line height at atlas resolution (pixels)
    private boolean initialized;

    public FontRenderer(Font[] fonts, float size) {
        this(fonts, size, 256, 4);
    }

    public FontRenderer(Font[] fonts, float size, int charactersPerPage, int paddingBetweenCharacters) {
        if (size <= 0) throw new IllegalArgumentException("size <= 0");
        if (fonts.length == 0) throw new IllegalArgumentException("fonts.length == 0");
        if (charactersPerPage <= 4) throw new IllegalArgumentException("charactersPerPage too small");
        if (paddingBetweenCharacters < 0) throw new IllegalArgumentException("padding < 0");

        this.size = size;
        this.charsPerPage = charactersPerPage;
        this.padding = paddingBetweenCharacters;
        init(fonts, size);
    }

    // ─── Public drawing API ──────────────────────────────────────

    public void drawString(GuiGraphics graphics, String text, float x, float y, int color, boolean dropShadow) {
        drawText(graphics, parse(text, color).getVisualOrderText(), x, y, color, dropShadow);
    }

    /** Draws only a soft glow halo around the text (does not draw the text itself).
     *  The glow inherits per-character color from {@code §}-style codes so each glyph
     *  bleeds its own hue. Call this <em>before</em> the shadow + main passes. */
    public void drawStringGlow(GuiGraphics graphics, String text, float x, float y, int color,
                               float radiusPx, float alphaMul) {
        drawTextGlow(graphics, parse(text, color).getVisualOrderText(), x, y, color, radiusPx, alphaMul);
    }

    public void drawTextGlow(GuiGraphics graphics, FormattedCharSequence text, float x, float y, int color,
                             float radiusPx, float alphaMul) {
        if (radiusPx <= 0f || alphaMul <= 0f) return;
        rebuildIfScaleChanged();

        if ((color & 0xFC000000) == 0) color |= 0xFF000000;
        int baseAlpha = (color >>> 24) & 0xFF;
        int baseRgb = color & 0x00FFFFFF;

        // Build a local per-page buffer so glow doesn't fight with the main draw pass.
        Map<Identifier, ObjectList<DrawEntry>> pages = new HashMap<>();
        float[] pen = { 0f };
        text.accept((index, style, codePoint) -> {
            int rgb = style.getColor() != null ? (style.getColor().getValue() & 0x00FFFFFF) : baseRgb;
            int argb = (baseAlpha << 24) | rgb;
            for (char ch : Character.toChars(codePoint)) {
                GlyphMap.Glyph glyph = locateGlyph(ch);
                if (glyph == null) continue;
                if (glyph.width() > 0 && glyph.height() > 0 && ch != ' ') {
                    pages.computeIfAbsent(glyph.parent().getTextureId(), k -> new ObjectArrayList<>())
                            .add(new DrawEntry(pen[0], 0, argb, glyph));
                }
                pen[0] += glyph.advance();
            }
            return true;
        });

        if (pages.isEmpty()) return;

        var pose = graphics.pose();
        float scale = 1.0f / this.multiplier;
        // Convert glow radius from GUI-space pixels to atlas-pixel offsets so
        // we can bake the direction offsets straight into per-glyph dx/dy and
        // avoid a pushMatrix/scale per direction (the old code did rings\u00d78 of them).
        float offset = Math.max(1.0f, radiusPx) * this.multiplier;
        // Pre-rounded 8-neighbour offsets in atlas pixels (no diagonal length
        // normalisation \u2014 the slight elongation reads as a softer halo).
        int[][] dirs = {
                {-1, -1}, { 0, -1}, { 1, -1},
                {-1,  0},           { 1,  0},
                {-1,  1}, { 0,  1}, { 1,  1}
        };
        // Distribute requested alpha across the 8 neighbours.
        float perDirAlpha = alphaMul / dirs.length;
        if (perDirAlpha <= 0f) return;

        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(scale, scale);
        int offI = Math.max(1, Math.round(offset));
        for (Map.Entry<Identifier, ObjectList<DrawEntry>> entry : pages.entrySet()) {
            Identifier pageId = entry.getKey();
            ObjectList<DrawEntry> list = entry.getValue();
            for (int i = 0, n = list.size(); i < n; i++) {
                DrawEntry de = list.get(i);
                GlyphMap.Glyph gl = de.glyph;
                GlyphMap parent = gl.parent();
                int a = (de.argb >>> 24) & 0xFF;
                int newA = Math.max(0, Math.min(255, Math.round(a * perDirAlpha)));
                if (newA == 0) continue;
                int tinted = (newA << 24) | (de.argb & 0x00FFFFFF);
                int baseX = Math.round(de.dx);
                int baseY = Math.round(de.dy);
                float u = (float) gl.u();
                float v = (float) gl.v();
                int gw = gl.width();
                int gh = gl.height();
                int pw = parent.getWidth();
                int ph = parent.getHeight();
                for (int[] d : dirs) {
                    graphics.blit(RenderPipelines.GUI_TEXTURED, pageId,
                            baseX + d[0] * offI, baseY + d[1] * offI,
                            u, v, gw, gh, pw, ph, tinted);
                }
            }
        }
        pose.popMatrix();
    }

    public void drawText(GuiGraphics graphics, FormattedCharSequence text, float x, float y, int color, boolean dropShadow) {
        rebuildIfScaleChanged();

        if ((color & 0xFC000000) == 0) color |= 0xFF000000;
        int alpha = (color >>> 24) & 0xFF;
        int baseRgb = dropShadow ? shadow(color) : (color & 0x00FFFFFF);

        // Buffer draw entries by texture page so we can issue one stream of blits per page.
        float[] pen = { 0f };

        synchronized (glyphPages) {
            text.accept((index, style, codePoint) -> {
                int rgb;
                if (style.getColor() != null) {
                    int c = style.getColor().getValue();
                    rgb = dropShadow ? shadow(c) : (c & 0x00FFFFFF);
                } else {
                    rgb = baseRgb;
                }
                int argb = (alpha << 24) | rgb;

                for (char ch : Character.toChars(codePoint)) {
                    GlyphMap.Glyph glyph = locateGlyph(ch);
                    if (glyph == null) continue;
                    if (glyph.width() > 0 && glyph.height() > 0 && ch != ' ') {
                        Identifier pageId = glyph.parent().getTextureId();
                        glyphPages.computeIfAbsent(pageId, k -> new ObjectArrayList<>())
                                .add(new DrawEntry(pen[0], 0, argb, glyph));
                    }
                    pen[0] += glyph.advance();
                }
                return true;
            });

            // Flush all pages under a single scale transform.
            var pose = graphics.pose();
            pose.pushMatrix();
            pose.translate(x, y);
            float scale = 1.0f / this.multiplier;
            pose.scale(scale, scale);

            for (Map.Entry<Identifier, ObjectList<DrawEntry>> entry : glyphPages.entrySet()) {
                Identifier pageId = entry.getKey();
                List<DrawEntry> entries = entry.getValue();
                for (DrawEntry de : entries) {
                    GlyphMap.Glyph g = de.glyph;
                    GlyphMap parent = g.parent();
                    graphics.blit(RenderPipelines.GUI_TEXTURED, pageId,
                            Math.round(de.dx), Math.round(de.dy),
                            (float) g.u(), (float) g.v(),
                            g.width(), g.height(),
                            parent.getWidth(), parent.getHeight(),
                            de.argb);
                }
            }

            pose.popMatrix();
            glyphPages.clear();
        }
    }

    // ─── Measurement ─────────────────────────────────────────────

    public static String stripControlCodes(String text) {
        if (text.indexOf('§') < 0) return text;
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§' && i + 1 < text.length()) { i++; continue; }
            sb.append(c);
        }
        return sb.toString();
    }

    public float getTextWidth(String text) {
        rebuildIfScaleChanged();
        String stripped = stripControlCodes(text);
        float adv = 0f;
        for (int i = 0; i < stripped.length(); i++) {
            GlyphMap.Glyph g = locateGlyph(stripped.charAt(i));
            if (g != null) adv += g.advance();
        }
        return adv / multiplier;
    }

    public float getTextWidth(FormattedCharSequence text) {
        rebuildIfScaleChanged();
        float[] adv = { 0f };
        text.accept((index, style, codePoint) -> {
            for (char ch : Character.toChars(codePoint)) {
                GlyphMap.Glyph g = locateGlyph(ch);
                if (g != null) adv[0] += g.advance();
            }
            return true;
        });
        return adv[0] / multiplier;
    }

    /** Returns the rendered line height (ascent + descent + leading) in GUI pixels. */
    public float getHeight() {
        return lineHeightPx / (float) multiplier;
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    private void rebuildIfScaleChanged() {
        int current = (int) Math.round(mc.getWindow().getGuiScale());
        if (current != previousGameScale) {
            close();
            init(this.fonts, this.size);
        }
    }

    private void init(Font[] fonts, float sizePx) {
        if (initialized) throw new IllegalStateException("Double call to init()");
        lock.writeLock().lock();
        try {
            int scale = (int) Math.round(mc.getWindow().getGuiScale());
            if (scale < 1) scale = 1;
            this.previousGameScale = scale;
            this.multiplier = scale;
            this.fonts = new Font[fonts.length];
            for (int i = 0; i < fonts.length; i++) {
                this.fonts[i] = fonts[i].deriveFont(sizePx * this.multiplier);
            }

            // Measure font-wide metrics once using a throwaway Graphics2D.
            BufferedImage probe = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            Graphics2D pg = probe.createGraphics();
            pg.setFont(this.fonts[0]);
            FontMetrics fm = pg.getFontMetrics();
            this.lineHeightPx = fm.getHeight();
            pg.dispose();

            initialized = true;
        } finally {
            lock.writeLock().unlock();
        }
    }

    private GlyphMap.Glyph locateGlyph(char ch) {
        lock.readLock().lock();
        try {
            for (GlyphMap m : maps) {
                if (m.contains(ch)) return m.getGlyph(ch);
            }
        } finally {
            lock.readLock().unlock();
        }
        int base = charsPerPage * (ch / charsPerPage);
        int top = Math.min(base + charsPerPage, Character.MAX_VALUE + 1);
        GlyphMap map = new GlyphMap(this.fonts, (char) base, (char) top, padding);
        lock.writeLock().lock();
        try {
            map.generate();
            maps.add(map);
        } finally {
            lock.writeLock().unlock();
        }
        return map.getGlyph(ch);
    }

    @Override
    public void close() {
        lock.writeLock().lock();
        try {
            for (GlyphMap m : maps) m.destroy();
            maps.clear();
            initialized = false;
        } finally {
            lock.writeLock().unlock();
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────

    private static int shadow(int rgb) {
        // Standard MC drop-shadow: divide each channel by 4, keep alpha mask.
        return (rgb & 0x00FCFCFC) >> 2;
    }

    /** Parses {@code §}-style legacy formatting codes into a styled component. */
    private static Component parse(String text, int defaultColor) {
        if (text.indexOf('§') < 0) {
            return Component.literal(text).withStyle(Style.EMPTY.withColor(defaultColor));
        }
        MutableComponent root = Component.literal("").withStyle(Style.EMPTY.withColor(defaultColor));
        Style style = Style.EMPTY.withColor(defaultColor);
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§' && i + 1 < text.length()) {
                if (run.length() > 0) {
                    root.append(Component.literal(run.toString()).withStyle(style));
                    run.setLength(0);
                }
                char code = Character.toLowerCase(text.charAt(++i));
                style = applyCode(style, code, defaultColor);
            } else {
                run.append(c);
            }
        }
        if (run.length() > 0) root.append(Component.literal(run.toString()).withStyle(style));
        return root;
    }

    private static Style applyCode(Style s, char code, int defaultColor) {
        return switch (code) {
            case '0' -> s.withColor(0xFF000000);
            case '1' -> s.withColor(0xFF0000AA);
            case '2' -> s.withColor(0xFF00AA00);
            case '3' -> s.withColor(0xFF00AAAA);
            case '4' -> s.withColor(0xFFAA0000);
            case '5' -> s.withColor(0xFFAA00AA);
            case '6' -> s.withColor(0xFFFFAA00);
            case '7' -> s.withColor(0xFFAAAAAA);
            case '8' -> s.withColor(0xFF555555);
            case '9' -> s.withColor(0xFF5555FF);
            case 'a' -> s.withColor(0xFF55FF55);
            case 'b' -> s.withColor(0xFF55FFFF);
            case 'c' -> s.withColor(0xFFFF5555);
            case 'd' -> s.withColor(0xFFFF55FF);
            case 'e' -> s.withColor(0xFFFFFF55);
            case 'f' -> s.withColor(0xFFFFFFFF);
            case 'r' -> Style.EMPTY.withColor(defaultColor);
            default  -> s;
        };
    }

    // ─── Internal ────────────────────────────────────────────────

    private record DrawEntry(float dx, float dy, int argb, GlyphMap.Glyph glyph) {}
}
