package me.hackware.client.mixin;

import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.utility.Chat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Mixin(EditBox.class)
public abstract class EditBoxMixin {

    @Shadow private Font font;
    @Shadow private String value;
    @Shadow private int displayPos;
    @Shadow private int highlightPos;

    @ModifyArg(
        method = "renderWidget",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;textHighlight(IIIIZ)V"
        ),
        index = 2
    )
    private int hackware$offsetSelectionEndX(int originalX2) {
        EditBox self = (EditBox) (Object) this;

        Chat chat = ModuleManager.get().getModule(Chat.class);
        if (chat == null || !chat.isEnabled() || !chat.shouldShowPlayerHeads()) return originalX2;

        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof ChatScreen chatScreen)) return originalX2;
        if (((ChatScreenAccessor) chatScreen).hackware$getInput() != (Object) this) return originalX2;
        if (mc.getConnection() == null || value.isEmpty()) return originalX2;

        String visible = font.plainSubstrByWidth(value.substring(displayPos), self.getInnerWidth());
        if (visible.isEmpty()) return originalX2;

        int highlightLocal = Mth.clamp(highlightPos - displayPos, 0, visible.length());
        if (highlightLocal <= 0) return originalX2;

        int headsBefore = hackware$countHeadsBefore(value, displayPos, visible.length(), highlightLocal, mc);
        if (headsBefore <= 0) return originalX2;

        int offsetPixels = headsBefore * font.width("   ");
        int maxRight = self.getX() + self.getWidth();
        return Math.min(originalX2 + offsetPixels, maxRight);
    }

    @Unique
    private static int hackware$countHeadsBefore(String fullText, int rangeStart, int rangeLen,
                                                 int charPos, Minecraft mc) {
        List<int[]> relevant = hackware$findRelevantHeads(fullText, rangeStart, rangeLen, mc);
        if (relevant.isEmpty()) return 0;

        int count = 0;
        for (int[] m : relevant) {
            if (m[0] < charPos) count++;
        }
        return count;
    }

    @Unique
    private static List<int[]> hackware$findRelevantHeads(String fullText, int rangeStart,
                                                           int rangeLen, Minecraft mc) {
        if (mc.getConnection() == null) return List.of();

        String fullLower = fullText.toLowerCase(Locale.ROOT);
        List<int[]> all = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
            String name = info.getProfile().name();
            if (name == null || name.length() < 2) continue;
            if (!seen.add(name.toLowerCase(Locale.ROOT))) continue;

            String nameLower = name.toLowerCase(Locale.ROOT);
            int from = 0;
            while (true) {
                int idx = fullLower.indexOf(nameLower, from);
                if (idx < 0) break;
                int end = idx + name.length();
                boolean leftOk = idx == 0 || !hackware$isWordChar(fullText.charAt(idx - 1));
                boolean rightOk = end >= fullText.length() || !hackware$isWordChar(fullText.charAt(end));
                if (leftOk && rightOk) all.add(new int[]{idx, name.length()});
                from = idx + 1;
            }
        }

        if (all.isEmpty()) return List.of();

        all.sort(Comparator.comparingInt((int[] a) -> a[0])
            .thenComparing(Comparator.comparingInt((int[] a) -> a[1]).reversed()));

        List<int[]> result = new ArrayList<>();
        int lastEnd = -1;
        int rangeEnd = rangeStart + rangeLen;
        for (int[] m : all) {
            if (m[0] < lastEnd) continue;
            lastEnd = m[0] + m[1];
            if (m[0] >= rangeStart && m[0] < rangeEnd) {
                result.add(new int[]{m[0] - rangeStart, m[1]});
            }
        }
        return result;
    }

    @Unique
    private static boolean hackware$isWordChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
            || (c >= '0' && c <= '9') || c == '_';
    }
}
