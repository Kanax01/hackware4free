package me.hackware.client.mixin;

import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import me.hackware.api.util.command.CommandHandler;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Injects custom command suggestions into the chat suggestion popup when
 * the input starts with the hackware command prefix.
 */
@Mixin(CommandSuggestions.class)
public class CommandSuggestionsMixin {

    @Shadow @Final
    EditBox input;

    @Shadow
    private CompletableFuture<Suggestions> pendingSuggestions;

    @Shadow
    private boolean keepSuggestions;

    @Inject(method = "updateCommandInfo", at = @At("TAIL"))
    private void hackware$injectSuggestions(CallbackInfo ci) {
        String text = input.getValue();
        String prefix = CommandHandler.get().getPrefix();
        if (!text.startsWith(prefix)) return;

        List<String> completions = CommandHandler.get().getSuggestions(text);
        if (completions.isEmpty()) return;

        // Find the start of the current word (after the last space)
        int wordStart = text.lastIndexOf(' ') + 1;

        // Build Brigadier Suggestions that only replace the current word
        List<Suggestion> suggList = new ArrayList<>();
        for (String s : completions) {
            // Extract only the last word portion from the full suggestion
            int suggWordStart = s.lastIndexOf(' ') + 1;
            String wordPortion = s.substring(suggWordStart);
            suggList.add(new Suggestion(StringRange.between(wordStart, text.length()), wordPortion));
        }

        pendingSuggestions = CompletableFuture.completedFuture(
                new Suggestions(StringRange.between(wordStart, text.length()), suggList)
        );

        // Don't recreate the suggestion list while a suggestion is being applied
        // (keepSuggestions is true during useSuggestion) — this preserves tabCycles
        if (!keepSuggestions) {
            ((CommandSuggestions) (Object) this).showSuggestions(false);
        }
    }
}
