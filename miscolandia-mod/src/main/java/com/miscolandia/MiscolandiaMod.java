package com.miscolandia;

import com.miscolandia.chat.ChatBridge;
import com.miscolandia.commands.MiscolandiaCommands;
import com.miscolandia.config.ModConfig;
import com.miscolandia.economy.EconomyService;
import com.miscolandia.enforcement.CustomsEnforcer;
import com.miscolandia.events.EventEngine;
import com.miscolandia.presentation.SlidePresenter;
import com.miscolandia.religion.ReligionService;
import com.miscolandia.supabase.SupabaseService;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MiscolandiaMod implements ModInitializer {
	public static final String MOD_ID = "miscolandia";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private ModConfig config;
	private SupabaseService supabase;
	private CustomsEnforcer enforcer;
	private EventEngine events;
	private EconomyService economy;
	private ReligionService religion;
	private SlidePresenter slides;
	private MiscolandiaCommands commands;
	private ChatBridge chatBridge;

	@Override
	public void onInitialize() {
		this.config = ModConfig.load(FabricLoader.getInstance().getGameDir());
		this.supabase = new SupabaseService(config);
		this.enforcer = new CustomsEnforcer(config, supabase);
		this.events = new EventEngine(config, supabase);
		this.economy = new EconomyService(supabase);
		this.religion = new ReligionService(config, supabase);
		this.slides = new SlidePresenter();
		this.commands = new MiscolandiaCommands(config, supabase, enforcer, events, economy, religion, slides);
		this.chatBridge = new ChatBridge(config, supabase, events, commands);

		enforcer.registerHooks();
		events.registerHooks();
		chatBridge.registerHooks();

		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
			commands.register(dispatcher);
		});

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			slides.onTick(server);
			events.onServerTick(server);
			religion.onServerTick(server);
		});

		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			supabase.start(server);
			LOGGER.info("[Miscolandia] Mega-Mod Fabric 26.4 listo (100% vanilla-world-safe).");
		});

		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			events.shutdown();
			supabase.shutdown();
			LOGGER.info("[Miscolandia] Recursos detenidos limpiamente.");
		});
	}
}
