package com.miscolandia.presentation;

import com.miscolandia.util.TextUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

public class SlidePresenter {
	public record Slide(
		int delayTicks,
		String title,
		String subtitle,
		String chat,
		String actionbar,
		ChatFormatting color,
		ChatFormatting subcolor,
		int stayTicks,
		String sound,
		boolean fireworks
	) {}

	private record ScheduledSlide(long fireTick, Slide slide) {}

	public static final List<Slide> PATCH_NOTES_V3 = List.of(
		new Slide(0, "MISCOLANDIA · FABRIC 26.4", "Mega-Mod Nativo v3.0 en vivo",
			"¡Bienvenidos a Minecraft 26.4 Oficial! La lógica del reino ahora corre nativa dentro de Fabric sin peso extra en GPU.",
			"✨ Patch Notes 1/6 · Fabric 26.4 + 100% Vanilla Safe", ChatFormatting.GOLD, ChatFormatting.AQUA, 90, "minecraft:entity.player.levelup", false),
		new Slide(110, "ADUANA Y PVP INSTANTÁNEO", "Cero comandos RCON · Cero lag",
			"Monopolios, permisos (/permiso), tratos (/trato) y duelos (/duelo) se validan al instante antes de romper o golpear.",
			"🛡 Protección nativa Fabric · 2/6", ChatFormatting.RED, ChatFormatting.YELLOW, 90, "minecraft:block.note_block.chime", false),
		new Slide(220, "10 EVENTOS DINÁMICOS", "BossBars reales y cero drops",
			"Luna de Sangre, Lluvia de Estrellas, Bendición de la Tierra, Veta Resonante, Carnaval y más con BossBar en pantalla.",
			"⚡ Eventos dinámicos nativos · 3/6", ChatFormatting.LIGHT_PURPLE, ChatFormatting.WHITE, 90, "minecraft:block.note_block.chime", false),
		new Slide(330, "PUENTE SUPABASE DIRECTO", "Anuncios web en ~10s + /ranking",
			"La web y Minecraft sincronizan directo por HTTP: hitos, obras, leyes, cédulas, crónicas, /pagar y /gps sin intermediarios.",
			"📡 Web ↔ Minecraft directo · 4/6", ChatFormatting.AQUA, ChatFormatting.WHITE, 90, "minecraft:block.note_block.chime", false),
		new Slide(440, "FESTIVIDADES Y CONSEJERO", "Calendario UTC-5 + Filósofo/Sacerdote",
			"Reclama aguinaldos en /fiesta y consulta al nuevo Consejero/Filósofo imparcial (evoluciona a Guía y Sacerdote de tu fe).",
			"🕯 Festividades y Lore vivo · 5/6", ChatFormatting.GREEN, ChatFormatting.WHITE, 90, "minecraft:block.note_block.chime", false),
		new Slide(550, "MUNDO 100% VANILLA SAFE", "Quita el mod cuando quieras sin daño",
			"Cero bloques/ítems modificados: el mapa sigue siendo Minecraft 26.4 puro hoy y en 3 años. ¡Disfruten, Miscolandia!",
			"✦ Patch Notes 6/6 · ¡A construir!", ChatFormatting.GOLD, ChatFormatting.GREEN, 100, "minecraft:ui.toast.challenge_complete", true)
	);

	private final Deque<ScheduledSlide> queue = new ArrayDeque<>();
	private long tickCount = 0L;

	public void onTick(MinecraftServer server) {
		tickCount++;
		while (!queue.isEmpty() && tickCount >= queue.peekFirst().fireTick()) {
			ScheduledSlide item = queue.pollFirst();
			Slide s = item.slide();
			if ((s.title() != null && !s.title().isBlank()) || (s.subtitle() != null && !s.subtitle().isBlank())) {
				TextUtil.broadcastTitle(server, s.title(), s.color(), s.subtitle(), s.subcolor(), 10, s.stayTicks(), 15);
			}
			if (s.actionbar() != null && !s.actionbar().isBlank()) {
				TextUtil.broadcastActionBar(server, s.actionbar(), s.subcolor());
			}
			if (s.chat() != null && !s.chat().isBlank()) {
				TextUtil.broadcastBadge(server, "✦", s.color(), s.chat(), ChatFormatting.WHITE);
			}
			if (s.sound() != null && !s.sound().isBlank()) {
				TextUtil.playSoundAll(server, s.sound(), 0.9f, 1.0f);
			}
			if (s.fireworks()) {
				TextUtil.spawnCelebrationFireworks(server, 4, new int[]{0xFFD700, 0x55FFFF, 0xFF55FF});
			}
		}
	}

	public synchronized void startSlides(List<Slide> slides) {
		queue.clear();
		for (Slide s : slides) {
			queue.addLast(new ScheduledSlide(tickCount + Math.max(0, s.delayTicks()), s));
		}
	}

	public synchronized int cancelAll() {
		int n = queue.size();
		queue.clear();
		return n;
	}

	public static List<Slide> parseCustom(String rawSpec) {
		String[] chunks = rawSpec.split("\\s*;;\\s*");
		List<Slide> out = new ArrayList<>();
		for (int i = 0; i < chunks.length && i < 14; i++) {
			String chunk = chunks[i].trim();
			if (chunk.isBlank()) continue;
			String[] parts = chunk.split("\\s*\\|\\s*", -1);
			String titulo = parts.length > 0 && !parts[0].isBlank() ? parts[0].trim() : "Miscolandia";
			String sub = parts.length > 1 ? parts[1].trim() : "";
			String chat = parts.length > 2 ? parts[2].trim() : "";
			boolean last = (i == Math.min(chunks.length, 14) - 1);
			out.add(new Slide(
				i * 100,
				TextUtil.truncate(titulo, 70),
				TextUtil.truncate(sub, 100),
				TextUtil.truncate(chat, 320),
				"📢 Presentación (" + (i + 1) + "/" + Math.min(chunks.length, 14) + ")",
				last ? ChatFormatting.AQUA : ChatFormatting.GOLD,
				ChatFormatting.WHITE,
				80,
				last ? "minecraft:ui.toast.challenge_complete" : "minecraft:block.note_block.chime",
				last
			));
		}
		return out;
	}
}
