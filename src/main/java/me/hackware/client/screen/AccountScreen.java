package me.hackware.client.screen;

import com.mojang.util.UndashedUuid;
import me.hackware.client.HackwareClient;
import me.hackware.client.systems.auth.MicrosoftLogin;
import me.hackware.client.systems.auth.SessionSwitcher;
import me.hackware.client.systems.cache.SkinCache;
import me.hackware.client.systems.config.AccountsConfig;
import me.hackware.client.ui.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Account management screen with header, scrollable content, and footer.
 * Layout mirrors ViaFabricPlus's VFPScreen style.
 */
public class AccountScreen extends Screen {

    private static final int HEADER_HEIGHT = 32;
    private static final int FOOTER_HEIGHT = 64;
    private static final int ENTRY_HEIGHT = 24;

    private final Screen parentScreen;
    private AccountList accountList;
    private Box headerBox;
    private Button loginButton;
    private Button removeButton;
    private Button doneButton;
    private boolean isLoggingIn;

    public AccountScreen(Screen parentScreen) {
        super(Component.empty());
        this.parentScreen = parentScreen;
    }

    @Override
    protected void init() {
        super.init();

        // --- Add Account button (top-right) ---
        this.addRenderableWidget(
            Button.builder(Component.literal("Add Account"), button -> addAccount())
                .pos(this.width - 105, 5)
                .size(100, 20)
                .build()
        );

        // --- Header title (1x scale, centered, matching multiplayer screen) ---
        headerBox = new Box()
            .top(11)
            .left(0)
            .position(Position.ABSOLUTE)
            .justify(JustifyContent.CENTER)
            .child(new Text("Accounts"));

        // --- Scrollable content list (full width, 300px row content) ---
        this.accountList = new AccountList(this.minecraft, this.width, this.height, HEADER_HEIGHT, FOOTER_HEIGHT, ENTRY_HEIGHT);
        this.addRenderableWidget(this.accountList);

        // Populate list from saved accounts (sorted alphabetically)
        var savedAccounts = AccountsConfig.get().getAccounts().stream()
            .sorted(Comparator.comparing(a -> a.username().toLowerCase()))
            .toList();

        for (AccountsConfig.AccountEntry account : savedAccounts) this.accountList.addEntry(new AccountList.Entry(account));

        // --- Footer buttons (row 1: Login / Remove, row 2: Done) ---
        this.loginButton = this.addRenderableWidget(
            Button.builder(Component.literal("Login"), button -> loginSelected())
                .pos(this.width / 2 - 102, this.height - 52)
                .size(100, 20)
                .build()
        );
        this.loginButton.active = false;

        this.removeButton = this.addRenderableWidget(
            Button.builder(Component.literal("Remove"), button -> removeSelected())
                .pos(this.width / 2 + 2, this.height - 52)
                .size(100, 20)
                .build()
        );
        this.removeButton.active = false;

        this.doneButton = this.addRenderableWidget(
            Button.builder(Component.translatable("gui.done"), button -> this.onClose())
                .pos(this.width / 2 - 102, this.height - 28)
                .size(204, 20)
                .build()
        );
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        headerBox.width(this.width);
        UIRenderer.render(headerBox, graphics, this.font, this.width, this.height);

        // Enable action buttons only when an entry is selected
        AccountList.Entry selected = this.accountList.getSelected();
        boolean hasSelection = selected != null;
        this.removeButton.active = hasSelection && !isLoggingIn;
        this.doneButton.active = !isLoggingIn;
        // Disable login if the selected account is already the active session
        boolean alreadyLoggedIn = hasSelection
            && this.minecraft.getUser().getName().equalsIgnoreCase(selected.getAccount().username());
        this.loginButton.active = hasSelection && !alreadyLoggedIn && !isLoggingIn;

        if (this.accountList.children().isEmpty()) {
            graphics.drawCenteredString(this.font, "No accounts", this.width / 2, this.height / 2 - this.font.lineHeight / 2, 0xAAAAAA);
        }
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(this.parentScreen);
    }

    /**
     * Re-authenticates the selected account using its stored refresh token.
     */
    private void loginSelected() {
        AccountList.Entry selected = this.accountList.getSelected();
        if (selected == null) return;

        AccountsConfig.AccountEntry account = selected.getAccount();
        this.isLoggingIn = true;
        new Thread(() -> {
            MicrosoftLogin.LoginData data = MicrosoftLogin.login(account.refreshToken());
            if (!data.isGood()) {
                HackwareClient.LOGGER.error("Failed to re-authenticate {}", account.username());
                Minecraft.getInstance().execute(() -> this.isLoggingIn = false);
                return;
            }

            // Update stored tokens (refresh token may have rotated)
            AccountsConfig.get().addOrUpdate(
                new AccountsConfig.AccountEntry(data.username, data.uuid, data.newRefreshToken)
            );

            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                SessionSwitcher.switchSession(new User(
                    data.username,
                    UndashedUuid.fromStringLenient(data.uuid),
                    data.mcToken,
                    Optional.empty(),
                    Optional.empty()
                ));
                // Refresh screen to reflect updated state
                mc.setScreen(new AccountScreen(parentScreen));
            });
        }, "hackware-account-login").start();
    }

    /**
     * Shows a confirmation dialog, then removes the selected account.
     */
    private void removeSelected() {
        AccountList.Entry selected = this.accountList.getSelected();
        if (selected == null) return;

        AccountsConfig.AccountEntry account = selected.getAccount();
        this.minecraft.setScreen(new ConfirmScreen(
            confirmed -> {
                if (confirmed) {
                    AccountsConfig.get().remove(account);
                }
                this.minecraft.setScreen(new AccountScreen(this.parentScreen));
            },
            Component.literal("Remove Account"),
            Component.literal("Are you sure you want to remove " + account.username() + "?")
        ));
    }

    /**
     * Starts the Microsoft OAuth login flow for a new account.
     */
    private void addAccount() {
        MicrosoftLogin.getRefreshToken(refreshToken -> {
            if (refreshToken == null) {
                HackwareClient.LOGGER.error("Microsoft login failed: no refresh token received");
                return;
            }

            MicrosoftLogin.LoginData data = MicrosoftLogin.login(refreshToken);
            if (!data.isGood()) {
                HackwareClient.LOGGER.error("Microsoft login failed: could not authenticate");
                return;
            }

            // Save account to config
            AccountsConfig.get().addOrUpdate(
                new AccountsConfig.AccountEntry(data.username, data.uuid, data.newRefreshToken)
            );

            // Set session on the main render thread
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                SessionSwitcher.switchSession(new User(
                    data.username,
                    UndashedUuid.fromStringLenient(data.uuid),
                    data.mcToken,
                    Optional.empty(),
                    Optional.empty()
                ));
                // Refresh screen to show newly added account
                mc.setScreen(new AccountScreen(parentScreen));
            });
        });
    }

    // ─── Scrollable list widget ───

    public static class AccountList extends ObjectSelectionList<AccountList.Entry> {

        public AccountList(Minecraft minecraft, int width, int height, int top, int bottom, int entryHeight) {
            super(minecraft, width, height - top - bottom, top, entryHeight);
        }

        @Override
        public int addEntry(Entry entry) {
            return super.addEntry(entry);
        }

        @Override
        public int getRowWidth() {
            return 300;
        }

        @Override
        protected void renderSelection(GuiGraphics graphics, AccountList.Entry entry, int color) {
            int x = entry.getX();
            int y = entry.getY();
            int r = x + entry.getWidth();
            int b = y + entry.getHeight();
            graphics.fill(x, y, r, b, color);
            graphics.fill(x + 1, y + 1, r - 1, b - 1, 0xFF000000);
        }

        // ─── List entry ───

        public static class Entry extends ObjectSelectionList.Entry<Entry> {
            private final AccountsConfig.AccountEntry account;
            private volatile Supplier<PlayerSkin> skinSupplier;

            public Entry(AccountsConfig.AccountEntry account) {
                this.account = account;
                UUID uuid = UndashedUuid.fromStringLenient(account.uuid());
                // Use SkinCache.lookup to fetch from Mojang (bare profiles have no textures)
                this.skinSupplier = SkinCache.get().lookup(uuid, account.username());
            }

            public AccountsConfig.AccountEntry getAccount() {
                return account;
            }

            @Override
            public Component getNarration() {
                return Component.literal(account.username());
            }

            @Override
            public void renderContent(GuiGraphics graphics, int mouseX, int mouseY, boolean hovered, float deltaTicks) {
                Minecraft mc = Minecraft.getInstance();
                int faceSize = 16;
                int textY = this.getContentY() + (this.getContentHeight() - mc.font.lineHeight) / 2 + 1;
                int headY = this.getContentY() + (this.getContentHeight() - faceSize) / 2;

                // Player head
                PlayerFaceRenderer.draw(graphics, skinSupplier.get(), this.getContentX() + 2, headY, faceSize);

                // Username (green if currently logged in)
                boolean loggedIn = mc.getUser().getName().equalsIgnoreCase(account.username());
                int nameColor = loggedIn ? 0xFF00FF00 : 0xFFFFFFFF;
                graphics.drawString(mc.font, account.username(), this.getContentX() + 2 + faceSize + 4, textY, nameColor);

                // Account type label, right-aligned
                String type = "Microsoft";
                int typeWidth = mc.font.width(type);
                graphics.drawString(mc.font, type, this.getContentRight() - typeWidth - 4, textY, 0xFF888888);
            }
        }
    }
}
