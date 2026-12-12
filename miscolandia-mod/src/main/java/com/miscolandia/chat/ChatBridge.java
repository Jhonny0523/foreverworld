package com.miscolandia.chat;

import com.miscolandia.commands.MiscolandiaCommands;
import com.miscolandia.config.ModConfig;
import com.miscolandia.events.EventEngine;
import com.miscolandia.supabase.SupabaseService;
import com.miscolandia.util.TextUtil;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import java.util.List;

public class ChatBridge {
	private final ModConfig cfg;
	private final SupabaseService supa;
	private final EventEngine events;
	private final MiscolandiaCommands commands;

	public ChatBridge(ModConfig cfg, SupabaseService supa, EventEngine events, MiscolandiaCommands commands) {
		this.cfg = cfg;
		this.supa = supa;
		this.events = events;
		this.commands = commands;
	}

	public void registerHooks() {
		ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, sender, params) -> {
			String txt = message.signedContent();
			if (txt != null && txt.startsWith("!")) {
				return !commands.handleChatBang(sender, txt);
			}
			// Also detect natural-language truce / duel announcements cleanly
			if (txt != null) {
				String norm = TextUtil.normalize(txt);
				if (norm.contains("vamos a hacer un trato") || norm.contains("te voy a entregar")) {
					commands.handleChatBang(sender, "!trato 3");
				} else if (norm.contains("vamos a hacer un duelo") || norm.contains("pvp consensuado")) {
					commands.handleChatBang(sender, "!duelo 10");
				}
			}
			return true;
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			ServerPlayer p = handler.getPlayer();
			events.onPlayerJoin(p);
			supa.pushFeed(p.getGameProfile().name() + " entró al servidor.");
			supa.triggerHeartbeatNow();

			List<SupabaseService.Highlight> hl = supa.getRecentHighlights();
			if (!hl.isEmpty()) {
				TextUtil.sendBadge(p, "Mientras no estabas", ChatFormatting.AQUA,
					String.join(" · ", hl.stream().map(h -> "[" + h.tag() + "] " + h.text()).toList()),
					ChatFormatting.WHITE);
			}

			// Bienvenida temática SOLO cuando el administrador activó explícitamente una temporada
			if (cfg.holidayAtmosphereEnabled && cfg.activeSeason != null && !"off".equalsIgnoreCase(cfg.activeSeason)) {
				switch (cfg.activeSeason.toLowerCase()) {
					case "diciembre", "navidad" -> {
						TextUtil.sendTitle(p, "✦ ¡FELIZ DICIEMBRE EN MISCOLANDIA! ✦", ChatFormatting.GOLD,
							"Nieve, farolitos y espíritu navideño activos", ChatFormatting.AQUA, 15, 75, 20);
						p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.PLAYERS, 0.8f, 1.2f);
					}
					case "velitas" -> TextUtil.sendTitle(p, "🕯 ¡NOCHE DE LAS VELITAS! 🕯", ChatFormatting.YELLOW,
						"Enciende un farolito y pide tu deseo en Miscolandia", ChatFormatting.GOLD, 15, 75, 20);
					case "halloween" -> TextUtil.sendTitle(p, "🎃 ¡NOCHE DE HALLOWEEN! 🎃", ChatFormatting.GOLD,
						"Cuidado con las sombras en el Forever Map", ChatFormatting.DARK_PURPLE, 15, 75, 20);
					case "amor_amistad" -> TextUtil.sendTitle(p, "💛 ¡AMOR Y AMISTAD! 💛", ChatFormatting.LIGHT_PURPLE,
						"Celebración especial en Miscolandia", ChatFormatting.GOLD, 15, 75, 20);
					default -> {}
				}
			}
		});

		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			ServerPlayer p = handler.getPlayer();
			events.onPlayerLeave(p);
			supa.pushFeed(p.getGameProfile().name() + " salió del servidor.");
			supa.triggerHeartbeatNow();
		});

		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (!(entity instanceof ServerPlayer p)) return;
			int x = (int) Math.floor(p.getX());
			int y = (int) Math.floor(p.getY());
			int z = (int) Math.floor(p.getZ());
			String dim = p.level().dimension().identifier().getPath();
			TextUtil.sendBadge(p, "Cartógrafo", ChatFormatting.DARK_AQUA,
				"Caíste en X " + x + ", Y " + y + ", Z " + z + " (" + dim + "). Tus cosas duran 5 min.", ChatFormatting.WHITE);
			supa.pushFeed(p.getGameProfile().name() + " murió en " + dim + " (" + x + ", " + y + ", " + z + ").");
		});
	}
}
