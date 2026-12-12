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
		new Slide(0, "MISCOLANDIA · FABRIC 26.4", "Mega-Mod v3.3 en vivo",
			"¡Bienvenidos a Minecraft 26.4 Oficial! 48 eventos 3D, música instrumental por Resource Pack, nieve real y Distant Horizons 256 chunks.",
			"✨ Patch Notes 1/6 · Fabric 26.4 + 100% Vanilla Safe", ChatFormatting.GOLD, ChatFormatting.AQUA, 90, "minecraft:entity.player.levelup", false),
		new Slide(110, "ADUANA EQUILIBRADA", "Aviso 1/2 en ActionBar · Cero fricción",
			"Quitar pasto ya es libre, los fundadores juntos colaboran sin trabas y tienes botones clicables para /trato 5 o /duelo 10.",
			"🛡 Modo equilibrado (suave | equilibrado | estricto) · 2/6", ChatFormatting.GOLD, ChatFormatting.YELLOW, 90, "minecraft:block.note_block.chime", false),
		new Slide(220, "48 EVENTOS 3D & MÚSICA", "Papá Noel volando, Nieve Real y Villancicos",
			"Trineo 3D con regalos en paracaídas, árbol de Navidad 3D, farolitos, aurora 3D y música instrumental nativa (/musica, /temporada).",
			"⚡ Coreografía 3D + Resource Pack Oficial · 3/6", ChatFormatting.LIGHT_PURPLE, ChatFormatting.WHITE, 90, "minecraft:block.note_block.chime", false),
		new Slide(330, "ECONOMÍA VIVA IN-GAME", "/saldo · /precio · /cambio · /contrato",
			"Consulta reservas, tasas DR↔CU en tiempo real, precios de catálogo, contratos de la web y pagos con campanada dorada.",
			"💰 Banco & Encargos directos · 4/6", ChatFormatting.AQUA, ChatFormatting.WHITE, 90, "minecraft:block.note_block.chime", false),
		new Slide(440, "SANTUARIOS Y CONVICCIÓN", "/fe · /altar · /academia · /bendicion",
			"Consagra un Altar de Fe o Academia de La Razón con aura ceremonial, bonificación en /ofrenda / /estudio y ambiente festivo.",
			"🕯 Religión, Razón y Festividades · 5/6", ChatFormatting.GREEN, ChatFormatting.WHITE, 90, "minecraft:block.note_block.chime", false),
		new Slide(550, "MUNDO 100% VANILLA SAFE", "Quita el mod cuando quieras sin daño",
			"Cero bloques/ítems custom: todo vive en vanilla y en la nube Supabase, descansando tu GPU. ¡A disfrutar, Miscolandia!",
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
