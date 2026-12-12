package com.miscolandia.events;

import com.miscolandia.util.TextUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * Espectáculos y estructuras 3D reales en cielo y entorno usando Display.BlockDisplay / TextDisplay 100% vanilla.
 */
public class SkySpectacleManager {
	private record StaticNode(ServerLevel lvl, UUID uuid, double x, double y, double z, float sx, float sy, float sz, boolean spin) {}

	private static class SkyLantern {
		final ServerLevel lvl;
		final UUID glassUuid, coreUuid;
		double x, y, z, maxY;
		final double vx, vz, phase;

		SkyLantern(ServerLevel lvl, UUID glassUuid, UUID coreUuid, double x, double y, double z, double maxY, double vx, double vz, double phase) {
			this.lvl = lvl;
			this.glassUuid = glassUuid;
			this.coreUuid = coreUuid;
			this.x = x; this.y = y; this.z = z;
			this.maxY = maxY;
			this.vx = vx; this.vz = vz;
			this.phase = phase;
		}
	}

	private record SkyOrbiter(
		ServerLevel lvl,
		UUID uuid,
		double radius,
		double heightOffset,
		double speed,
		double phase,
		float sx,
		float sy,
		float sz
	) {}

	private static final String TAG = "fw_evento";
	private final Random rng = new Random();
	private final List<StaticNode> nodes = new ArrayList<>();
	private final List<SkyLantern> lanterns = new ArrayList<>();
	private final List<SkyOrbiter> orbiters = new ArrayList<>();
	private final List<StaticNode> flagStrips = new ArrayList<>();
	private ServerLevel primaryLvl;
	private double ballX, ballTopY, ballZ;
	private UUID newYearBallUuid, newYearCoreUuid, newYearLabelUuid;
	private int ageTicks = 0;

	public synchronized void spawnForEvent(MinecraftServer server, String eventId) {
		clear(server);
		if (server == null || eventId == null) return;
		ServerPlayer anchor = firstOverworldPlayer(server);
		if (anchor == null) return;
		this.primaryLvl = anchor.level();
		this.ageTicks = 0;

		switch (eventId) {
			case "diciembre_magico", "nochebuena_navidad" -> spawnChristmasTree(anchor);
			case "novena_aguinaldos" -> {
				spawnChristmasTree(anchor);
				spawnNovenaStar(anchor);
			}
			case "aurora_boreal" -> spawnAuroraRibbons(anchor);
			case "luna_sangre" -> spawnSkyMoon(anchor, TextUtil.block("red_concrete"), Blocks.MAGMA_BLOCK.defaultBlockState(), "🩸 Luna de Sangre");
			case "eclipse_sombras" -> spawnSkyMoon(anchor, Blocks.OBSIDIAN.defaultBlockState(), TextUtil.block("purple_stained_glass"), "☠ Eclipse de Sombras");
			case "halloween_brujas" -> spawnFlyingPumpkins(anchor);
			case "veinte_julio" -> spawnColombianFlag(anchor);
			case "anio_nuevo" -> spawnNewYearBall(anchor);
			default -> {}
		}
	}

	public synchronized void tick(MinecraftServer server, String eventId, long remainingMs) {
		if (server == null || eventId == null) return;
		ageTicks += 2;

		// Girar estrellas, lunas o adornos estáticos
		for (StaticNode n : nodes) {
			if (!n.spin()) continue;
			Entity ent = n.lvl().getEntity(n.uuid());
			if (ent instanceof Display.BlockDisplay bd) {
				TextUtil.updateDisplayTransform(bd, n.sx(), n.sy(), n.sz(), ageTicks * 0.05f, 0.25f, ageTicks * 0.03f);
			}
		}

		// Aurora ondula suavemente sobre el cielo
		if (eventId.equals("aurora_boreal") && !orbiters.isEmpty()) {
			ServerPlayer anchor = firstOverworldPlayer(server);
			if (anchor != null) {
				for (SkyOrbiter o : orbiters) {
					Entity ent = o.lvl().getEntity(o.uuid());
					if (!(ent instanceof Display.BlockDisplay bd)) continue;
					double t = ageTicks * 0.025 + o.phase();
					double px = anchor.getX() + (o.phase() - 8.5) * 3.8;
					double py = anchor.getY() + o.heightOffset() + Math.sin(t) * 2.4;
					double pz = anchor.getZ() + Math.cos(t * 0.8) * 9.0;
					bd.setPos(px, py, pz);
					TextUtil.updateDisplayTransform(bd, o.sx(), o.sy(), o.sz(), (float) (Math.sin(t * 0.5) * 0.4), 0.15f, 0f);
				}
			}
		}

		// Calabazas voladoras de Halloween giran alrededor de los jugadores
		if (eventId.equals("halloween_brujas") && !orbiters.isEmpty()) {
			ServerPlayer anchor = firstOverworldPlayer(server);
			if (anchor != null) {
				for (SkyOrbiter o : orbiters) {
					Entity ent = o.lvl().getEntity(o.uuid());
					if (!(ent instanceof Display.BlockDisplay bd)) continue;
					double a = ageTicks * o.speed() + o.phase();
					double px = anchor.getX() + Math.cos(a) * o.radius();
					double py = anchor.getY() + o.heightOffset() + Math.sin(a * 2.0) * 1.8;
					double pz = anchor.getZ() + Math.sin(a) * o.radius();
					bd.setPos(px, py, pz);
					TextUtil.updateDisplayTransform(bd, o.sx(), o.sy(), o.sz(), (float) -a, 0f, 0f);
					o.lvl().sendParticles(ParticleTypes.SOUL_FIRE_FLAME, px, py - 0.5, pz, 1, 0.1, 0.1, 0.1, 0.01);
				}
			}
		}

		// Bandera tricolor colombiana ondeando en el cielo (20 de Julio)
		if (eventId.equals("veinte_julio") && !flagStrips.isEmpty()) {
			for (int i = 0; i < flagStrips.size(); i++) {
				StaticNode s = flagStrips.get(i);
				Entity ent = s.lvl().getEntity(s.uuid());
				if (ent instanceof Display.BlockDisplay bd) {
					double wave = Math.sin(ageTicks * 0.18 + i * 0.6) * 0.7;
					bd.setPos(s.x(), s.y() + Math.cos(ageTicks * 0.12 + i * 0.4) * 0.25, s.z() + wave);
				}
			}
		}

		// Farolitos 3D ascendiendo al cielo en Noche de Velitas y Novena
		if (eventId.equals("noche_velitas") || eventId.equals("novena_aguinaldos")) {
			tickLanterns(server, eventId.equals("noche_velitas") ? 18 : 8);
		}

		// Esfera de Año Nuevo bajando en los últimos 15 segundos
		if (eventId.equals("anio_nuevo") && newYearBallUuid != null && primaryLvl != null) {
			double frac = Math.min(1.0, Math.max(0.0, remainingMs / 15_000.0));
			double y = (ballTopY - 11.0) + frac * 11.0;
			if (primaryLvl.getEntity(newYearBallUuid) instanceof Display.BlockDisplay bd) {
				bd.setPos(ballX, y, ballZ);
				TextUtil.updateDisplayTransform(bd, 2.8f, 2.8f, 2.8f, ageTicks * 0.08f, ageTicks * 0.04f, 0f);
			}
			if (primaryLvl.getEntity(newYearCoreUuid) instanceof Display.BlockDisplay core) {
				core.setPos(ballX, y, ballZ);
				TextUtil.updateDisplayTransform(core, 3.2f, 3.2f, 3.2f, -ageTicks * 0.06f, 0.78f, ageTicks * 0.05f);
			}
			if (primaryLvl.getEntity(newYearLabelUuid) instanceof Display.TextDisplay lbl) {
				lbl.setPos(ballX, y + 2.6, ballZ);
			}
			primaryLvl.sendParticles(ParticleTypes.END_ROD, ballX, y, ballZ, 4, 1.5, 1.5, 1.5, 0.04);
		}
	}

	private void spawnChristmasTree(ServerPlayer anchor) {
		ServerLevel lvl = anchor.level();
		int tx = (int) Math.floor(anchor.getX()) + 9;
		int tz = (int) Math.floor(anchor.getZ()) + 4;
		int ty = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, tx, tz);
		double cx = tx + 0.5, cz = tz + 0.5;

		// Tronco
		addStatic(lvl, cx, ty + 1.0, cz, Blocks.SPRUCE_LOG.defaultBlockState(), 1.2f, 2.2f, 1.2f, false);
		// 6 pisos cónicos frondosos de abeto + ornamentos brillantes
		BlockState[] ornBlocks = {
			TextUtil.block("red_wool"),
			Blocks.GOLD_BLOCK.defaultBlockState(),
			Blocks.EMERALD_BLOCK.defaultBlockState(),
			Blocks.GLOWSTONE.defaultBlockState(),
			Blocks.SEA_LANTERN.defaultBlockState()
		};
		for (int tier = 0; tier < 6; tier++) {
			float w = 5.4f - tier * 0.78f;
			double ly = ty + 2.6 + tier * 1.25;
			addStatic(lvl, cx, ly, cz, Blocks.SPRUCE_LEAVES.defaultBlockState(), w, 1.2f, w, false);
			int ornCount = Math.max(3, 6 - tier);
			for (int k = 0; k < ornCount; k++) {
				double a = (tier * 0.65) + k * (Math.PI * 2.0 / ornCount);
				double r = (w * 0.52);
				BlockState ob = ornBlocks[(tier + k) % ornBlocks.length];
				addStatic(lvl, cx + Math.cos(a) * r, ly, cz + Math.sin(a) * r, ob, 0.42f, 0.42f, 0.42f, true);
			}
		}
		// Estrella dorada giratoria en la punta (~11 bloques de altura)
		addStatic(lvl, cx, ty + 10.6, cz, Blocks.GOLD_BLOCK.defaultBlockState(), 1.15f, 1.15f, 1.15f, true);
		addStatic(lvl, cx, ty + 10.6, cz, Blocks.GLOWSTONE.defaultBlockState(), 0.85f, 1.45f, 0.85f, true);

		// Cajas de regalos decorativas al pie del árbol
		addStatic(lvl, cx - 2.0, ty + 0.45, cz + 1.4, TextUtil.block("red_concrete"), 0.9f, 0.9f, 0.9f, false);
		addStatic(lvl, cx + 1.8, ty + 0.45, cz - 1.5, TextUtil.block("lime_concrete"), 0.85f, 0.85f, 0.85f, false);
		addStatic(lvl, cx + 1.6, ty + 0.40, cz + 1.6, TextUtil.block("yellow_concrete"), 0.78f, 0.78f, 0.78f, false);

		UUID label = TextUtil.spawnTextBanner(lvl, cx, ty + 12.1, cz,
			Component.literal("🎄 Árbol de Navidad de Miscolandia 🎄").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), TAG);
		if (label != null) nodes.add(new StaticNode(lvl, label, cx, ty + 12.1, cz, 1, 1, 1, false));
	}

	private void spawnNovenaStar(ServerPlayer anchor) {
		ServerLevel lvl = anchor.level();
		double sx = anchor.getX() - 4.0, sy = anchor.getY() + 14.5, sz = anchor.getZ() - 4.0;
		addStatic(lvl, sx, sy, sz, Blocks.GOLD_BLOCK.defaultBlockState(), 1.8f, 1.8f, 1.8f, true);
		addStatic(lvl, sx, sy, sz, Blocks.GLOWSTONE.defaultBlockState(), 2.3f, 0.8f, 0.8f, true);
		UUID label = TextUtil.spawnTextBanner(lvl, sx, sy + 2.2, sz,
			Component.literal("✦ ★ Estrella de la Novena ★ ✦").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD), TAG);
		if (label != null) nodes.add(new StaticNode(lvl, label, sx, sy + 2.2, sz, 1, 1, 1, false));
	}

	private void spawnAuroraRibbons(ServerPlayer anchor) {
		ServerLevel lvl = anchor.level();
		BlockState[] colors = {
			TextUtil.block("lime_stained_glass"),
			TextUtil.block("cyan_stained_glass"),
			TextUtil.block("purple_stained_glass"),
			TextUtil.block("light_blue_stained_glass")
		};
		for (int i = 0; i < 18; i++) {
			BlockState bs = colors[i % colors.length];
			UUID id = TextUtil.spawnBlockDisplay(lvl, anchor.getX(), anchor.getY() + 24.0, anchor.getZ(), bs, 3.6f, 5.2f, 0.55f, 0f, 0f, 0f, TAG);
			if (id != null) orbiters.add(new SkyOrbiter(lvl, id, 0, 24.0, 0.03, i, 3.6f, 5.2f, 0.55f));
		}
	}

	private void spawnSkyMoon(ServerPlayer anchor, BlockState primary, BlockState secondary, String label) {
		ServerLevel lvl = anchor.level();
		double mx = anchor.getX(), my = anchor.getY() + 26.0, mz = anchor.getZ() + 14.0;
		addStatic(lvl, mx, my, mz, primary, 5.5f, 5.5f, 5.5f, true);
		addStatic(lvl, mx, my, mz, secondary, 6.2f, 4.2f, 4.2f, true);
		UUID lbl = TextUtil.spawnTextBanner(lvl, mx, my + 4.4, mz, Component.literal(label).withStyle(ChatFormatting.RED, ChatFormatting.BOLD), TAG);
		if (lbl != null) nodes.add(new StaticNode(lvl, lbl, mx, my + 4.4, mz, 1, 1, 1, false));
	}

	private void spawnFlyingPumpkins(ServerPlayer anchor) {
		ServerLevel lvl = anchor.level();
		for (int i = 0; i < 8; i++) {
			UUID id = TextUtil.spawnBlockDisplay(lvl, anchor.getX(), anchor.getY() + 6.0, anchor.getZ(),
				Blocks.JACK_O_LANTERN.defaultBlockState(), 1.25f, 1.25f, 1.25f, 0f, 0f, 0f, TAG);
			if (id != null) {
				orbiters.add(new SkyOrbiter(lvl, id, 9.0 + (i % 3) * 3.5, 4.5 + (i % 4) * 1.8, 0.045 + (i % 2) * 0.02, i * (Math.PI / 4.0), 1.25f, 1.25f, 1.25f));
			}
		}
	}

	private void spawnColombianFlag(ServerPlayer anchor) {
		ServerLevel lvl = anchor.level();
		double bx = anchor.getX() + 6.0, by = anchor.getY() + 15.0, bz = anchor.getZ();
		for (int col = 0; col < 8; col++) {
			double fx = bx + col * 1.4;
			addFlagStrip(lvl, fx, by + 2.2, bz, TextUtil.block("yellow_concrete"), 1.4f, 2.2f, 0.25f);
			addFlagStrip(lvl, fx, by + 0.55, bz, TextUtil.block("blue_concrete"), 1.4f, 1.1f, 0.25f);
			addFlagStrip(lvl, fx, by - 0.55, bz, TextUtil.block("red_concrete"), 1.4f, 1.1f, 0.25f);
		}
	}

	private void addFlagStrip(ServerLevel lvl, double x, double y, double z, BlockState bs, float sx, float sy, float sz) {
		UUID id = TextUtil.spawnBlockDisplay(lvl, x, y, z, bs, sx, sy, sz, 0f, 0f, 0f, TAG);
		if (id != null) flagStrips.add(new StaticNode(lvl, id, x, y, z, sx, sy, sz, false));
	}

	private void spawnNewYearBall(ServerPlayer anchor) {
		ServerLevel lvl = anchor.level();
		this.ballX = anchor.getX();
		this.ballTopY = anchor.getY() + 22.0;
		this.ballZ = anchor.getZ() + 8.0;
		this.newYearBallUuid = TextUtil.spawnBlockDisplay(lvl, ballX, ballTopY, ballZ, Blocks.GOLD_BLOCK.defaultBlockState(), 2.8f, 2.8f, 2.8f, 0f, 0f, 0f, TAG);
		this.newYearCoreUuid = TextUtil.spawnBlockDisplay(lvl, ballX, ballTopY, ballZ, Blocks.SEA_LANTERN.defaultBlockState(), 3.2f, 3.2f, 3.2f, 0f, 0.78f, 0f, TAG);
		this.newYearLabelUuid = TextUtil.spawnTextBanner(lvl, ballX, ballTopY + 2.6, ballZ,
			Component.literal("🎆 ESFERA DE AÑO NUEVO · MISCOLANDIA 🎆").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), TAG);
	}

	private void tickLanterns(MinecraftServer server, int targetCount) {
		Iterator<SkyLantern> it = lanterns.iterator();
		while (it.hasNext()) {
			SkyLantern l = it.next();
			l.y += 0.14;
			l.x += l.vx + Math.sin(ageTicks * 0.05 + l.phase) * 0.05;
			l.z += l.vz + Math.cos(ageTicks * 0.05 + l.phase) * 0.05;
			if (l.y >= l.maxY) {
				TextUtil.discardEntity(l.lvl, l.glassUuid);
				TextUtil.discardEntity(l.lvl, l.coreUuid);
				it.remove();
				continue;
			}
			if (l.lvl.getEntity(l.glassUuid) instanceof Display d1) d1.setPos(l.x, l.y, l.z);
			if (l.lvl.getEntity(l.coreUuid) instanceof Display d2) d2.setPos(l.x, l.y, l.z);
			if (ageTicks % 6 == 0) {
				l.lvl.sendParticles(ParticleTypes.SMALL_FLAME, l.x, l.y - 0.5, l.z, 1, 0.05, 0.05, 0.05, 0.01);
			}
		}

		ServerPlayer anchor = firstOverworldPlayer(server);
		if (anchor == null) return;
		ServerLevel lvl = anchor.level();
		while (lanterns.size() < targetCount) {
			double lx = anchor.getX() + rng.nextInt(37) - 18;
			double lz = anchor.getZ() + rng.nextInt(37) - 18;
			double ly = anchor.getY() + 1.5 + rng.nextDouble() * 4.0;
			BlockState glass = rng.nextBoolean() ? TextUtil.block("yellow_stained_glass") : TextUtil.block("orange_stained_glass");
			UUID gId = TextUtil.spawnBlockDisplay(lvl, lx, ly, lz, glass, 0.9f, 1.15f, 0.9f, 0f, 0f, 0f, TAG);
			UUID cId = TextUtil.spawnBlockDisplay(lvl, lx, ly, lz, Blocks.GLOWSTONE.defaultBlockState(), 0.45f, 0.55f, 0.45f, 0f, 0f, 0f, TAG);
			if (gId != null && cId != null) {
				lanterns.add(new SkyLantern(lvl, gId, cId, lx, ly, lz, anchor.getY() + 28.0 + rng.nextInt(12),
					(rng.nextDouble() - 0.5) * 0.06, (rng.nextDouble() - 0.5) * 0.06, rng.nextDouble() * 6.28));
			} else {
				break;
			}
		}
	}

	private void addStatic(ServerLevel lvl, double x, double y, double z, BlockState bs, float sx, float sy, float sz, boolean spin) {
		UUID id = TextUtil.spawnBlockDisplay(lvl, x, y, z, bs, sx, sy, sz, 0f, 0f, 0f, TAG);
		if (id != null) nodes.add(new StaticNode(lvl, id, x, y, z, sx, sy, sz, spin));
	}

	public synchronized void clear(MinecraftServer server) {
		for (StaticNode n : nodes) TextUtil.discardEntity(n.lvl(), n.uuid());
		for (SkyLantern l : lanterns) {
			TextUtil.discardEntity(l.lvl, l.glassUuid);
			TextUtil.discardEntity(l.lvl, l.coreUuid);
		}
		for (SkyOrbiter o : orbiters) TextUtil.discardEntity(o.lvl(), o.uuid());
		for (StaticNode s : flagStrips) TextUtil.discardEntity(s.lvl(), s.uuid());
		if (primaryLvl != null) {
			TextUtil.discardEntity(primaryLvl, newYearBallUuid);
			TextUtil.discardEntity(primaryLvl, newYearCoreUuid);
			TextUtil.discardEntity(primaryLvl, newYearLabelUuid);
		}
		nodes.clear();
		lanterns.clear();
		orbiters.clear();
		flagStrips.clear();
		newYearBallUuid = null;
		newYearCoreUuid = null;
		newYearLabelUuid = null;
		primaryLvl = null;
	}

	private static ServerPlayer firstOverworldPlayer(MinecraftServer server) {
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (p.level().dimension().identifier().getPath().equals("overworld")) return p;
		}
		return null;
	}
}
