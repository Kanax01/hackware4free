package me.hackware.api.util.command.commands;

import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.command.CommandUtil;
import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.systems.modules.Category;

import java.util.Collections;
import java.util.List;

public class FunCommand extends CommandUtil {

    public FunCommand() {
        super("fun", "Toggle the hidden Fun category in ClickGUI", "");
    }

    @Override
    public void execute(String[] args) {
        Category fun = Category.FUN;
        fun.setUnlocked(!fun.isUnlocked());

        // Force ClickGUI to rebuild panels so the new category appears/disappears
        ClickGUIScreen gui = ClickGUIScreen.getInstance();
        if (gui.modulesTab != null) {
            gui.modulesTab.panels.clear();
        }

        String state = fun.isUnlocked() ? "&avisible" : "&chidden";
        ChatUtils.send("&8[&d\u2605&8] &7Fun category is now " + state + "&7.");
    }

    @Override
    public List<String> getSuggestions(String[] args) {
        return Collections.emptyList();
    }
}
