package me.hackware.client;

import java.util.HashSet;
import java.util.Set;

import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.blaze3d.platform.InputConstants;

import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.util.AntiDebug;
import me.hackware.api.util.MainThreadWatchdog;
import me.hackware.api.util.NotificationSound;
import me.hackware.api.util.command.CommandHandler;
import me.hackware.api.util.command.commands.ClickGuiCommand;
import me.hackware.api.util.command.commands.CoordsCommand;
import me.hackware.api.util.command.commands.FakePlayerCommand;
import me.hackware.api.util.command.commands.FunCommand;
import me.hackware.api.util.command.commands.ModuleCommand;
import me.hackware.api.util.command.commands.NbtCommand;
import me.hackware.api.util.command.commands.PacketLogCommand;
import me.hackware.api.util.command.commands.PrefixCommand;
import me.hackware.api.util.command.commands.RelationsCommand;
import me.hackware.api.util.command.commands.SaveKitCommand;
import me.hackware.api.util.tooltip.BannerTooltipComponent;
import me.hackware.api.util.tooltip.ContainerTooltipComponent;
import me.hackware.api.util.tooltip.MapTooltipComponent;
import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.systems.TotemPopTracker;
import me.hackware.client.systems.cache.Capes;
import me.hackware.client.systems.cache.SkinCache;
import me.hackware.client.systems.config.AccountsConfig;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.config.MacroConfig;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.input.InputTracker;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.client.ClickGui;
import me.hackware.client.systems.modules.categories.client.Colors;
import me.hackware.client.systems.modules.categories.client.Fonts;
import me.hackware.client.systems.modules.categories.client.IRC;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.categories.client.Placements;
import me.hackware.client.systems.modules.categories.client.Rotations;
import me.hackware.client.systems.modules.categories.client.ViaTweaks;
import me.hackware.client.systems.modules.categories.combat.AnchorAura;
import me.hackware.client.systems.modules.categories.combat.AutoArmor;
import me.hackware.client.systems.modules.categories.combat.AutoCrystal;
import me.hackware.client.systems.modules.categories.combat.AutoMine;
import me.hackware.client.systems.modules.categories.combat.AutoTotem;
import me.hackware.client.systems.modules.categories.combat.AutoTrap;
import me.hackware.client.systems.modules.categories.combat.AutoWeapon;
import me.hackware.client.systems.modules.categories.combat.BasePlace;
import me.hackware.client.systems.modules.categories.combat.MaceAura;
import me.hackware.client.systems.modules.categories.combat.PearlBlocker;
import me.hackware.client.systems.modules.categories.combat.PearlPhase;
import me.hackware.client.systems.modules.categories.combat.KeyPotion;
import me.hackware.client.systems.modules.categories.combat.QuickPearl;
import me.hackware.client.systems.modules.categories.combat.Palantir;
import me.hackware.client.systems.modules.categories.combat.PistonCrystal;
import me.hackware.client.systems.modules.categories.combat.Surround;
import me.hackware.client.systems.modules.categories.combat.SwordAura;
import me.hackware.client.systems.modules.categories.fun.BlockInteractionOracle;
import me.hackware.client.systems.modules.categories.fun.BoatClip;
import me.hackware.client.systems.modules.categories.fun.BoatFly;
import me.hackware.client.systems.modules.categories.fun.BoatPhase;
import me.hackware.client.systems.modules.categories.fun.ChunkLoadESP;
import me.hackware.client.systems.modules.categories.fun.KeepaliveRTT;
import me.hackware.client.systems.modules.categories.fun.MobCapAnalyzer;
import me.hackware.client.systems.modules.categories.fun.RegionPearlPhase;
import me.hackware.client.systems.modules.categories.fun.PositionDesync;
import me.hackware.client.systems.modules.categories.fun.RegionBorderGlitch;
import me.hackware.client.systems.modules.categories.fun.SharedRNGCracker;
import me.hackware.client.systems.modules.categories.fun.SlideFly;
import me.hackware.client.systems.modules.categories.fun.SpawnWaveDetector;
import me.hackware.client.systems.modules.categories.fun.TeleportQueue;
import me.hackware.client.systems.modules.categories.fun.TickRateMap;
import me.hackware.client.systems.modules.categories.fun.VehicleTeleport;
import me.hackware.client.systems.modules.categories.movement.Accelerate;
import me.hackware.client.systems.modules.categories.movement.AutoWalk;
import me.hackware.client.systems.modules.categories.movement.ElytraBounce;
import me.hackware.client.systems.modules.categories.movement.ElytraControl;
import me.hackware.client.systems.modules.categories.movement.Freecam;
import me.hackware.client.systems.modules.categories.movement.HoleSnap;
import me.hackware.client.systems.modules.categories.movement.InventoryMove;
import me.hackware.client.systems.modules.categories.movement.LongJump;
import me.hackware.client.systems.modules.categories.movement.NoJumpDelay;
import me.hackware.client.systems.modules.categories.movement.NoSlow;
import me.hackware.client.systems.modules.categories.movement.ReverseStep;
import me.hackware.client.systems.modules.categories.movement.ShulkerFly;
import me.hackware.client.systems.modules.categories.movement.Speed;
import me.hackware.client.systems.modules.categories.movement.Sprint;
import me.hackware.client.systems.modules.categories.movement.Step;
import me.hackware.client.systems.modules.categories.movement.TickShift;
import me.hackware.client.systems.modules.categories.movement.Velocity;
import me.hackware.client.systems.modules.categories.player.AirPlace;
import me.hackware.client.systems.modules.categories.player.AntiAFK;
import me.hackware.client.systems.modules.categories.player.AutoEat;
import me.hackware.client.systems.modules.categories.player.AutoRekit;
import me.hackware.client.systems.modules.categories.player.AutoTool;
import me.hackware.client.systems.modules.categories.player.AutoXP;
import me.hackware.client.systems.modules.categories.player.ChestSwap;
import me.hackware.client.systems.modules.categories.player.FastUse;
import me.hackware.client.systems.modules.categories.player.InventoryTweaks;
import me.hackware.client.systems.modules.categories.player.MiddleClick;
import me.hackware.client.systems.modules.categories.player.Multitask;
import me.hackware.client.systems.modules.categories.player.NameProtect;
import me.hackware.client.systems.modules.categories.player.NoRotate;
import me.hackware.client.systems.modules.categories.player.Portals;
import me.hackware.client.systems.modules.categories.player.Replenish;
import me.hackware.client.systems.modules.categories.player.RotationLock;
import me.hackware.client.systems.modules.categories.player.SilentMine;
import me.hackware.client.systems.modules.categories.render.SmoothCamera;
import me.hackware.client.systems.modules.categories.render.Ambience;
import me.hackware.client.systems.modules.categories.render.BlockSelection;
import me.hackware.client.systems.modules.categories.render.Breadcrumbs;
import me.hackware.client.systems.modules.categories.render.BreakIndicators;
import me.hackware.client.systems.modules.categories.render.Chams;
import me.hackware.client.systems.modules.categories.render.ClientTime;
import me.hackware.client.systems.modules.categories.render.ESP;
import me.hackware.client.systems.modules.categories.render.FreeLook;
import me.hackware.client.systems.modules.categories.render.Fullbright;
import me.hackware.client.systems.modules.categories.render.LogoutSpots;
import me.hackware.client.systems.modules.categories.render.Nametags;
import me.hackware.client.systems.modules.categories.render.Icons;
import me.hackware.client.systems.modules.categories.render.NoRender;
import me.hackware.client.systems.modules.categories.render.PhaseESP;
import me.hackware.client.systems.modules.categories.render.Search;
import me.hackware.client.systems.modules.categories.render.Shaders;
import me.hackware.client.systems.modules.categories.render.StorageESP;
import me.hackware.client.systems.modules.categories.render.Thumbnails;
import me.hackware.client.systems.modules.categories.render.PopEffects;
import me.hackware.client.systems.modules.categories.render.Tooltips;
import me.hackware.client.systems.modules.categories.render.Tracers;
import me.hackware.client.systems.modules.categories.render.ViewModel;
import me.hackware.client.systems.modules.categories.render.Zoom;
import me.hackware.client.systems.modules.categories.utility.AutoDisconnect;
import me.hackware.client.systems.modules.categories.utility.AutoEject;
import me.hackware.client.systems.modules.categories.utility.AutoReconnect;
import me.hackware.client.systems.modules.categories.utility.AutoRename;
import me.hackware.client.systems.modules.categories.utility.AutoTrim;
import me.hackware.client.systems.modules.categories.utility.Chat;
import me.hackware.client.systems.modules.categories.utility.InstantPearl;
import me.hackware.client.systems.modules.categories.utility.InventorySorter;
import me.hackware.client.systems.modules.categories.utility.Notifier;
import me.hackware.client.systems.modules.categories.utility.SoundBlocker;
import me.hackware.client.systems.modules.categories.utility.StashNotifier;
import me.hackware.client.systems.modules.categories.utility.Tablist;
import me.hackware.client.systems.modules.categories.world.AutoBreeder;
import me.hackware.client.systems.modules.categories.world.AutoPortal;
import me.hackware.client.systems.modules.categories.world.CarpetBomber;
import me.hackware.client.systems.modules.categories.world.Nuker;
import me.hackware.client.systems.modules.categories.world.Printer;
import me.hackware.client.systems.modules.categories.world.Scaffold;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.rekit.RekitSystem;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.TooltipComponentCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.KeyMapping.Category;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

public class HackwareClient implements ClientModInitializer {
	public static final Logger LOGGER = LoggerFactory.getLogger(BuildConstants.ARCHIVES_BASE_NAME);

	@Override
	public void onInitializeClient() {
		LOGGER.info("Hackware client initializing...");

		// Anti-debug: check for debuggers/agents before doing anything sensitive
		AntiDebug.runStartupChecks();

		AccountsConfig.get().load();
		RelationsConfig.get().load();
		MacroConfig.get().load();
		SkinCache.get().init();
		Capes.init();
		TotemPopTracker.get().init();
		NotificationSound.registerSounds();
		InputTracker.get().init();

		// Register custom particles + their client-side sprite factories
		me.hackware.client.render.particle.HackwareParticles.init();
		net.fabricmc.fabric.api.client.particle.v1.ParticleFactoryRegistry.getInstance()
			.register(me.hackware.client.render.particle.HackwareParticles.SPED,
				me.hackware.client.render.particle.SpedParticle.Provider::new);
		net.fabricmc.fabric.api.client.particle.v1.ParticleFactoryRegistry.getInstance()
			.register(me.hackware.client.render.particle.HackwareParticles.TRANS,
				me.hackware.client.render.particle.TransParticle.Provider::new);

		// Register modules (alphabetical per category)
		ModuleManager mgr = ModuleManager.get();
		// Combat
		mgr.register(new AnchorAura());
		mgr.register(new AutoArmor());
		mgr.register(new AutoCrystal());
		mgr.register(new AutoMine());
		mgr.register(new AutoTrap());
        mgr.register(new AutoTotem());
        mgr.register(new AutoWeapon());
		mgr.register(new BasePlace());
        mgr.register(new MaceAura());
		mgr.register(new PearlBlocker());
        mgr.register(new PearlPhase());
        mgr.register(new QuickPearl());
        mgr.register(new KeyPotion());
        mgr.register(new Palantir());
        mgr.register(new PistonCrystal());
        mgr.register(new Surround());
        mgr.register(new SwordAura());
		// Render
		mgr.register(new SmoothCamera());
		mgr.register(new Ambience());
		mgr.register(new BlockSelection());
		mgr.register(new BreakIndicators());
		mgr.register(new Breadcrumbs());
		mgr.register(new Chams());
		mgr.register(new ClientTime());
		mgr.register(new ESP());
		mgr.register(new FreeLook());
		mgr.register(new Fullbright());
		mgr.register(new Icons());
		mgr.register(new LogoutSpots());
		mgr.register(new Nametags());
		mgr.register(new NoRender());
		mgr.register(new PhaseESP());
		mgr.register(new Search());
		mgr.register(new Shaders());
		mgr.register(new StorageESP());
		mgr.register(new Thumbnails());
		mgr.register(new Tooltips());
		mgr.register(new Tracers());
		mgr.register(new ViewModel());
		mgr.register(new PopEffects());
		mgr.register(new Zoom());
		// Movement
		mgr.register(new Accelerate());
		mgr.register(new AutoWalk());
		mgr.register(new ElytraBounce());
		mgr.register(new ElytraControl());
		mgr.register(new Freecam());
		mgr.register(new HoleSnap());
		mgr.register(new LongJump());
		mgr.register(new InventoryMove());
		mgr.register(new NoJumpDelay());
		mgr.register(new NoSlow());
		mgr.register(new ReverseStep());
		mgr.register(new ShulkerFly());
		mgr.register(new Speed());
		mgr.register(new Sprint());
		mgr.register(new Step());
		mgr.register(new TickShift());
		mgr.register(new Velocity());
		// Player
		mgr.register(new AirPlace());
		mgr.register(new AntiAFK());
		mgr.register(new AutoEat());
		mgr.register(new AutoTool());
		mgr.register(new AutoXP());
		mgr.register(new ChestSwap());
		mgr.register(new FastUse());
		mgr.register(new InventoryTweaks());
		mgr.register(new MiddleClick());
		mgr.register(new Multitask());
		mgr.register(new NameProtect());
		mgr.register(new AutoRekit());
		mgr.register(new NoRotate());
		mgr.register(new Placements());
		mgr.register(new Portals());
		// AntiCheat
		mgr.register(new IRC());
		mgr.register(new Replenish());
		mgr.register(new RotationLock());
		mgr.register(new SilentMine());
		mgr.register(new Rotations());
		mgr.register(new ViaTweaks());
		// World
		mgr.register(new AutoBreeder());
		mgr.register(new AutoPortal());
		mgr.register(new CarpetBomber());
		mgr.register(new Nuker());
		mgr.register(new Printer());
		mgr.register(new Scaffold());
		// Utility
		mgr.register(new AutoDisconnect());
		mgr.register(new AutoEject());
		mgr.register(new AutoReconnect());
		mgr.register(new AutoRename());
		mgr.register(new AutoTrim());
		mgr.register(new Chat());
		mgr.register(new InstantPearl());
		mgr.register(new InventorySorter());
		mgr.register(new Notifier());
		if (BuildConstants.DEV_BUILD) mgr.register(new me.hackware.dev.PacketLogger());
		mgr.register(new SoundBlocker());
		mgr.register(new StashNotifier());
		mgr.register(new Tablist());
		// Client
		mgr.register(new ClickGui());
		mgr.register(new Colors());
		mgr.register(new Fonts());
		mgr.register(new PacketLimits());

		// Fun (hidden by default — unlock with .fun command)
		mgr.register(new BlockInteractionOracle());
		mgr.register(new BoatClip());
		mgr.register(new BoatFly());
		mgr.register(new BoatPhase());
		mgr.register(new ChunkLoadESP());
		mgr.register(new KeepaliveRTT());
		mgr.register(new MobCapAnalyzer());
		mgr.register(new PositionDesync());
		mgr.register(new RegionBorderGlitch());
		mgr.register(new RegionPearlPhase());
		mgr.register(new SharedRNGCracker());
		mgr.register(new SlideFly());
		mgr.register(new SpawnWaveDetector());
		mgr.register(new TeleportQueue());
		mgr.register(new TickRateMap());
		mgr.register(new VehicleTeleport());

		// Load module config (after all modules are registered)
		ConfigManager.get().load();

		// Load saved kit data (rekit system)
		RekitSystem.get().load();

		// Activate modules that were saved as enabled
		for (Module module : mgr.getModules()) {
			module.activateFromConfig();
		}

		// Initialize the rotation system (tick handler)
		RotationManager.get().init();

		// Initialize HUD elements (after config so saved positions are loaded)
		me.hackware.client.screen.clickgui.hud.HudManager.get().init();

		// Initialize the swap manager (tick handler)
		me.hackware.api.manager.SwapManager.get().init();

		// Initialize block placement manager (event handler)
		BlockPlacementManager.get().init();

		// Initialize movement manager (velocity/jump auditing)
		me.hackware.api.manager.MovementManager.get().init();

		// Initialize interaction manager (item use/attack auditing)
		me.hackware.api.manager.InteractionManager.get().init();

		// Initialize server info manager (TPS / ping tracking)
		me.hackware.api.util.ServerTPSUtils.get().init();

		// Initialize debug packet feed (dev builds only)
		if (BuildConstants.DEV_BUILD) {
			me.hackware.dev.PacketDebugFeed.get().init();
		}

		// Register custom tooltip component factory for container/map/banner previews
		TooltipComponentCallback.EVENT.register(data -> {
			if (data instanceof ContainerTooltipComponent c) return c;
			if (data instanceof MapTooltipComponent m) return m;
			if (data instanceof BannerTooltipComponent b) return b;
			return null;
		});

		// Register commands
		CommandHandler cmdHandler = CommandHandler.get();
		cmdHandler.register(new FunCommand());
		cmdHandler.register(new PrefixCommand());
		cmdHandler.register(new FakePlayerCommand());
		cmdHandler.register(new RelationsCommand("relations"));
		cmdHandler.register(new RelationsCommand("friend"));
		cmdHandler.register(new RelationsCommand("enemy"));
		cmdHandler.register(new SaveKitCommand());
		cmdHandler.register(new PacketLogCommand());
		cmdHandler.register(new CoordsCommand());
		cmdHandler.register(new NbtCommand());
		cmdHandler.register(new ClickGuiCommand());
		// Register a module command for each module (.<module> <setting> <value>)
		for (Module m : mgr.getModules()) {
			cmdHandler.register(new ModuleCommand(m));
		}

		// Start the main-thread watchdog (logs stack trace on stalls)
		MainThreadWatchdog.start();

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			MainThreadWatchdog.tick();
			AntiDebug.tick();
			InputTracker inputTracker = InputTracker.get();

			// ClickGUI open key — sourced exclusively from the ClickGui module setting.
			// Only open from the tick path when no screen is up. In-screen toggle/close is
			// handled by ClickGUIScreen.keyPressed / ScreenMixin to avoid double-firing.
			ClickGui clickGuiModule = ClickGui.get();
			if (clickGuiModule != null && clickGuiModule.openKey.isBound()) {
				int openCode = clickGuiModule.openKey.get();
				int pc = inputTracker.getPressCount(openCode);
				if (pc > 0) {
					inputTracker.clearPress(openCode);
					if (client.screen == null) {
						ClickGUIScreen.open(null);
					}
				}
			}

			// Module keybinds (only when no screen is open)
			if (client.screen == null && client.getWindow() != null) {
				Set<Integer> processedPresses = new HashSet<>();
				for (Module module : ModuleManager.get().getModules()) {
					KeybindSetting kb = module.getKeybind();
					if (!kb.isBound()) {
						continue;
					}
					int code = kb.get();
					if (kb.getMode() == KeybindSetting.KeybindMode.TOGGLE) {
						int pressCount = inputTracker.getPressCount(code);
						if (pressCount > 0) {
							processedPresses.add(code);
							for (int i = 0; i < pressCount; i++) {
								module.toggle();
							}
						}
					} else {
						boolean down = inputTracker.isDown(code);
						if (down && !module.isEnabled()) {
							module.setEnabled(true);
						} else if (!down && module.isEnabled()) {
							module.setEnabled(false);
						}
					}
				}
				// ── Macro keybinds ──
				for (MacroConfig.Macro macro : MacroConfig.get().getAll()) {
					if (!macro.isBound()) {
						continue;
					}
					int code = macro.getKeyCode();
					int pressCount = inputTracker.getPressCount(code);
					if (pressCount > 0) {
						processedPresses.add(code);
						// Fire all commands on rising edge, routing through the
						// full chat pipeline (ChatSendEvent → CommandHandler → IRC etc.)
						for (int i = 0; i < pressCount; i++) {
							for (String cmd : macro.getCommands()) {
								me.hackware.api.event.impl.network.ChatSendEvent chatEvt =
									me.hackware.api.event.EventBus.get().post(
										new me.hackware.api.event.impl.network.ChatSendEvent(cmd));
								if (chatEvt.isCancelled()) continue; // handled by IRC or another listener
								String msg = chatEvt.getMessage();
								if (CommandHandler.get().dispatch(msg)) {
									// Handled as a hackware command (prefix match)
								} else if (msg.startsWith("/")) {
									client.player.connection.sendCommand(msg.substring(1));
								} else {
									client.player.connection.sendChat(msg);
								}
							}
						}
					}
				}
				for (int code : processedPresses) {
					inputTracker.clearPress(code);
				}
			} else if (client.screen instanceof AbstractContainerScreen<?> && client.getWindow() != null) {
				// AutoRekit keybind works inside container screens
				ModuleManager.get().getModule("AutoRekit").ifPresent(module -> {
					KeybindSetting kb = module.getKeybind();
					if (!kb.isBound()) {
						return;
					}
					int code = kb.get();
					if (kb.getMode() == KeybindSetting.KeybindMode.TOGGLE) {
						int pressCount = inputTracker.getPressCount(code);
						for (int i = 0; i < pressCount; i++) module.toggle();
						if (pressCount > 0) inputTracker.clearPress(code);
					} else {
						boolean down = inputTracker.isDown(code);
						if (down && !module.isEnabled()) module.setEnabled(true);
						else if (!down && module.isEnabled()) module.setEnabled(false);
					}
				});
				for (Module module : ModuleManager.get().getModules()) {
					if (module.getName().equalsIgnoreCase("AutoRekit")) {
						continue;
					}
					KeybindSetting kb = module.getKeybind();
					if (kb.isBound()) {
						inputTracker.clearPress(kb.get());
					}
				}
				for (MacroConfig.Macro macro : MacroConfig.get().getAll()) {
					if (macro.isBound()) {
						inputTracker.clearPress(macro.getKeyCode());
					}
				}
			} else {
				for (Module module : ModuleManager.get().getModules()) {
					KeybindSetting kb = module.getKeybind();
					if (kb.isBound()) {
						inputTracker.clearPress(kb.get());
					}
				}
				for (MacroConfig.Macro macro : MacroConfig.get().getAll()) {
					if (macro.isBound()) {
						inputTracker.clearPress(macro.getKeyCode());
					}
				}
			}
		});
	}
}
