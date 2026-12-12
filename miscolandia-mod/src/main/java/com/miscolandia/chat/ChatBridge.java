package com.miscolandia.chat;

import com.miscolandia.commands.MiscolandiaCommands;
import com.miscolandia.events.EventEngine;
import com.miscolandia.supabase.SupabaseService;
import com.miscolandia.util.TextUtil;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

public class ChatBridge {
	private final SupabaseService supa;
	private final EventEngine events;
	private final MiscolandiaCommands commands;

	public ChatBridge(SupabaseService supa, EventEngine events, MiscolandiaCommands commands) {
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
