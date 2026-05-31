package me.hackware.api.util.tooltip;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;

/**
 * A tooltip line that renders a status effect with an optional mob effect icon.
 * Used by the Tooltips module when "Show Icons" is enabled.
 */
public class StatusEffectTooltipLine implements ClientTooltipComponent {

    public enum IconPosition { BEFORE, AFTER, NONE }

    private static final int ICON_SIZE = 9;     // rendered size (18×18 sprite scaled to 9×9)
    private static final int ICON_GAP = 2;      // gap between icon and text
    private static final int DURATION_GAP = 6;  // minimum gap between name and right-aligned duration

    private final MobEffectInstance effect;
    private final IconPosition iconPosition;
    private final Component nameComponent;
    private final Component durationComponent;  // null if infinite

    // Lazily computed on the render thread (font.width / getVisualOrderText can trigger OpenGL glyph baking)
    private FormattedCharSequence nameText;
    private int nameWidth = -1;
    private FormattedCharSequence durationText;
    private int durationWidth;

    public StatusEffectTooltipLine(MobEffectInstance effect, float probability, IconPosition iconPosition, Font font) {
        this.effect = effect;
        this.iconPosition = iconPosition;

        this.nameComponent = formatNameOnly(effect, probability);

        if (!effect.isInfiniteDuration()) {
            this.durationComponent = Component.literal(formatDuration(effect.getDuration()))
                .withStyle(ChatFormatting.WHITE);
        } else {
            this.durationComponent = null;
        }
    }

    /** Ensures font-dependent fields are computed (must be called on the render thread). */
    private void ensureBaked(Font font) {
        if (nameWidth >= 0) return; // already computed
        this.nameText = nameComponent.getVisualOrderText();
        this.nameWidth = font.width(this.nameText);
        if (durationComponent != null) {
            this.durationText = durationComponent.getVisualOrderText();
            this.durationWidth = font.width(this.durationText);
        } else {
            this.durationText = null;
            this.durationWidth = 0;
        }
    }

    @Override
    public int getHeight(Font font) {
        ensureBaked(font);
        return iconPosition != IconPosition.NONE ? Math.max(ICON_SIZE, font.lineHeight) + 1 : font.lineHeight + 1;
    }

    @Override
    public int getWidth(Font font) {
        ensureBaked(font);
        int base = nameWidth;
        if (iconPosition != IconPosition.NONE) {
            base += ICON_SIZE + ICON_GAP;
        }
        if (durationText != null) {
            base += DURATION_GAP + durationWidth;
        }
        return base;
    }

    @Override
    public void renderText(GuiGraphics graphics, Font font, int x, int y) {
        ensureBaked(font);
        int textX = x;
        if (iconPosition == IconPosition.BEFORE) {
            textX = x + ICON_SIZE + ICON_GAP;
        }
        // Nudge text down 1px to better center with the icon
        int textY = y + 1;
        if (iconPosition != IconPosition.NONE && ICON_SIZE > font.lineHeight) {
            textY = y + (ICON_SIZE - font.lineHeight) / 2 + 1;
        }
        graphics.drawString(font, nameText, textX, textY, 0xFFFFFFFF);
    }

    @Override
    public void renderImage(Font font, int x, int y, int tooltipWidth, int tooltipHeight, GuiGraphics graphics) {
        ensureBaked(font);
        // Draw icon
        if (iconPosition != IconPosition.NONE) {
            Identifier sprite = Gui.getMobEffectSprite(effect.getEffect());

            int iconX;
            if (iconPosition == IconPosition.BEFORE) {
                iconX = x;
            } else { // AFTER
                iconX = x + nameWidth + ICON_GAP;
            }

            // Vertically center icon when text makes the line taller
            int iconY = y;
            if (ICON_SIZE < font.lineHeight) {
                iconY = y + (font.lineHeight - ICON_SIZE) / 2;
            }

            // Scale 18×18 sprite down to 9×9
            graphics.pose().pushMatrix();
            float scale = ICON_SIZE / 18.0f;
            graphics.pose().translate(iconX, iconY);
            graphics.pose().scale(scale, scale);
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, 0, 0, 18, 18);
            graphics.pose().popMatrix();
        }

        // Draw duration right-aligned (shifted down 1px to match name text)
        if (durationText != null) {
            int durX = x + tooltipWidth - durationWidth;
            int durY = y + 1;
            if (iconPosition != IconPosition.NONE && ICON_SIZE > font.lineHeight) {
                durY = y + (ICON_SIZE - font.lineHeight) / 2 + 1;
            }
            graphics.drawString(font, durationText, durX, durY, 0xFFFFFFFF);
        }
    }

    /** Formats the effect text component (name + amplifier + duration + probability) for plain-text mode. */
    public static Component formatEffectTextPublic(MobEffectInstance effect, float probability) {
        return formatEffectText(effect, probability);
    }

    /** Formats name only (name + amplifier + probability, no duration). Used for left-side rendering. */
    private static Component formatNameOnly(MobEffectInstance effect, float probability) {
        MobEffect mobEffect = effect.getEffect().value();

        // Effect name
        MutableComponent name = Component.translatable(effect.getDescriptionId());

        // Amplifier (Level II+)
        if (effect.getAmplifier() > 0) {
            name = Component.translatable("potion.withAmplifier", name,
                Component.translatable("potion.potency." + effect.getAmplifier()));
        }

        // Color by effect's particle color
        int effectColor = mobEffect.getColor();
        MutableComponent line = name.withStyle(Style.EMPTY.withColor(effectColor));

        // Probability suffix for <100%
        if (probability < 1.0f) {
            MutableComponent result = Component.empty().append(line);
            result.append(Component.literal(" (" + Math.round(probability * 100) + "%)")
                .withStyle(ChatFormatting.GRAY));
            return result;
        }

        return line;
    }

    /** Formats the full effect text (name + amplifier + duration + probability) for plain-text fallback. */
    private static Component formatEffectText(MobEffectInstance effect, float probability) {
        MobEffect mobEffect = effect.getEffect().value();

        // Effect name
        MutableComponent name = Component.translatable(effect.getDescriptionId());

        // Amplifier (Level II+)
        if (effect.getAmplifier() > 0) {
            name = Component.translatable("potion.withAmplifier", name,
                Component.translatable("potion.potency." + effect.getAmplifier()));
        }

        // Duration
        if (!effect.isInfiniteDuration()) {
            name = Component.translatable("potion.withDuration", name,
                Component.literal(formatDuration(effect.getDuration())));
        }

        // Color by effect's particle color
        int effectColor = mobEffect.getColor();
        MutableComponent line = name.withStyle(Style.EMPTY.withColor(effectColor));

        // Probability suffix for <100%
        if (probability < 1.0f) {
            MutableComponent result = Component.empty().append(line);
            result.append(Component.literal(" (" + Math.round(probability * 100) + "%)")
                .withStyle(ChatFormatting.GRAY));
            return result;
        }

        return line;
    }

    /** Formats an effect duration in ticks as "M:SS". */
    private static String formatDuration(int ticks) {
        int totalSeconds = ticks / 20;
        int minutes = totalSeconds / 60;
        int seconds = totalSeconds % 60;
        return String.format("%d:%02d", minutes, seconds);
    }
}
