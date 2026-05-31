package me.hackware.client.systems.config;

import me.hackware.client.HackwareClient;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * NBT-backed storage for Microsoft accounts.
 * Saves to {@code <instance>/hackware/accounts.nbt}.
 * <p>
 * Each account is stored as a CompoundTag with:
 * - "username" (String)
 * - "uuid" (String, undashed)
 * - "refreshToken" (String)
 */
public class AccountsConfig {

    private static final AccountsConfig INSTANCE = new AccountsConfig();

    private final Path configDir;
    private final Path configFile;
    private final List<AccountEntry> accounts = new ArrayList<>();

    private AccountsConfig() {
        Path gameDir = Minecraft.getInstance().gameDirectory.toPath();
        this.configDir = gameDir.resolve("hackware");
        this.configFile = configDir.resolve("accounts.nbt");
    }

    public static AccountsConfig get() {
        return INSTANCE;
    }

    // ─── Account entry ───

    public record AccountEntry(String username, String uuid, String refreshToken) {
        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putString("username", username);
            tag.putString("uuid", uuid);
            tag.putString("refreshToken", refreshToken);
            return tag;
        }

        public static AccountEntry fromTag(CompoundTag tag) {
            var username = tag.getString("username");
            var uuid = tag.getString("uuid");
            var refreshToken = tag.getString("refreshToken");

            if (username.isEmpty() || uuid.isEmpty() || refreshToken.isEmpty()) {
                return null;
            }

            return new AccountEntry(username.get(), uuid.get(), refreshToken.get());
        }
    }

    // ─── Public API ───

    public List<AccountEntry> getAccounts() {
        return Collections.unmodifiableList(accounts);
    }

    /**
     * Adds or updates an account. If an account with the same UUID already exists,
     * it is replaced (refresh token and username may have changed).
     */
    public void addOrUpdate(AccountEntry entry) {
        accounts.removeIf(existing -> existing.uuid().equals(entry.uuid()));
        accounts.add(entry);
        save();
    }

    public void remove(AccountEntry entry) {
        if (accounts.removeIf(existing -> existing.uuid().equals(entry.uuid()))) {
            save();
        }
    }

    public int size() {
        return accounts.size();
    }

    // ─── NBT serialization ───

    private CompoundTag toTag() {
        CompoundTag root = new CompoundTag();
        ListTag list = new ListTag();

        for (AccountEntry account : accounts) {
            list.add(account.toTag());
        }

        root.put("accounts", list);
        return root;
    }

    private void fromTag(CompoundTag root) {
        accounts.clear();

        ListTag list = root.getListOrEmpty("accounts");
        HackwareClient.LOGGER.info("[AccountsConfig] fromTag: list has {} entries", list.size());
        for (int i = 0; i < list.size(); i++) {
            var compound = list.getCompound(i);
            if (compound.isEmpty()) {
                HackwareClient.LOGGER.warn("[AccountsConfig] Entry {} is not a CompoundTag, skipping", i);
                continue;
            }

            AccountEntry entry = AccountEntry.fromTag(compound.get());
            if (entry != null) {
                HackwareClient.LOGGER.info("[AccountsConfig] Loaded account: {}", entry.username());
                accounts.add(entry);
            } else {
                HackwareClient.LOGGER.warn("[AccountsConfig] Entry {} failed to deserialize, skipping", i);
            }
        }
    }

    // ─── File I/O ───

    public void save() {
        try {
            Files.createDirectories(configDir);

            // Write to temp file first, then atomic move
            Path tempFile = Files.createTempFile(configDir, "accounts", ".nbt.tmp");
            NbtIo.write(toTag(), tempFile);

            try {
                Files.move(tempFile, configFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tempFile, configFile, StandardCopyOption.REPLACE_EXISTING);
            }

            HackwareClient.LOGGER.debug("Saved {} account(s) to {}", accounts.size(), configFile);
        } catch (IOException e) {
            HackwareClient.LOGGER.error("Failed to save accounts config", e);
        }
    }

    public void load() {
        if (!Files.exists(configFile)) {
            HackwareClient.LOGGER.debug("No accounts config found at {}, starting fresh", configFile);
            return;
        }

        try {
            CompoundTag root = NbtIo.read(configFile);
            if (root != null) {
                fromTag(root);
                HackwareClient.LOGGER.info("Loaded {} account(s) from {}", accounts.size(), configFile);
            }
        } catch (IOException e) {
            HackwareClient.LOGGER.error("Failed to load accounts config from {}", configFile, e);
        }
    }
}
