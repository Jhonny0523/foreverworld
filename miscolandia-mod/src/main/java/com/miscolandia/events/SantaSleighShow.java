package com.miscolandia.events;

import com.miscolandia.util.TextUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * Espectáculo aéreo 3D de Papá Noel con 4 renos (incluido Rodolfo) + regalos con paracaídas.
 * 100% BlockDisplay / TextDisplay vanilla con tag fw_evento.
 */
public class SantaSleighShow {
	private record PartDef(
		UUID uuid,
		double localR,
		double localY,
		double localF,
		float sx,
		float sy,
		float sz,
		int gallopPhase
	) {}

	private static class ParachuteGift {
		final ServerLevel level;
		final double x, z, targetY;
		double y;
		final UUID boxUuid;
		final UUID ribbonUuid;
		final UUID canopyUuid;
		UUID labelUuid;
		boolean landed = false;
		final long expiresAt;

		ParachuteGift(ServerLevel level, double x, double y, double z, double targetY, UUID boxUuid, UUID ribbonUuid, UUID canopyUuid, long expiresAt) {
			this.level = level;
			this.x = x; this.y = y; this.z = z;
			this.targetY = targetY;
			this.boxUuid = boxUuid;
			this.ribbonUuid = ribbonUuid;
			this.canopyUuid = canopyUuid;
			this.expiresAt = expiresAt;
		}
	}

	private static final String TAG = "fw_evento";
	private final Random rng = new Random();

	private boolean active = false;
	private ServerLevel level;
	private double centerX, centerZ, baseY;
	private int ageTicks = 0;
	private UUID bannerUuid;
	private final List<PartDef> parts = new ArrayList<>();
	private final List<ParachuteGift> gifts = new ArrayList<>();

	public synchronized void start(MinecraftServer server) {
		stop(server);
		if (server == null) return;
		List<ServerPlayer> overworldPlayers = overworldPlayers(server);
		if (overworldPlayers.isEmpty()) return;

		ServerPlayer anchor = overworldPlayers.get(0);
		this.level = anchor.level();
		this.centerX = anchor.getX();
		this.centerZ = anchor.getZ();
		this.baseY = anchor.getY();
		this.ageTicks = 0;
		this.active = true;

		double x = centerX + 28.0, y = baseY + 20.0, z = centerZ;
		// Trineo (patines dorados + cabina roja + farol + saco de regalos)
		addPart(x, y, z, -0.85, -0.65, 0.0, 0.22f, 0.22f, 3.2f, 0, Blocks.GOLD_BLOCK.defaultBlockState());
		addPart(x, y, z,  0.85, -0.65, 0.0, 0.22f, 0.22f, 3.2f, 0, Blocks.GOLD_BLOCK.defaultBlockState());
		addPart(x, y, z,  0.0,  -0.25, 0.0, 1.75f, 0.45f, 2.7f, 0, TextUtil.block("red_concrete"));
		addPart(x, y, z, -0.80,  0.30, -0.05, 0.24f, 0.72f, 2.5f, 0, TextUtil.block("red_concrete"));
		addPart(x, y, z,  0.80,  0.30, -0.05, 0.24f, 0.72f, 2.5f, 0, TextUtil.block("red_concrete"));
		addPart(x, y, z,  0.0,   0.38, -1.28, 1.82f, 0.85f, 0.28f, 0, TextUtil.block("red_wool"));
		addPart(x, y, z,  0.0,   0.35,  1.28, 1.82f, 0.80f, 0.28f, 0, Blocks.GOLD_BLOCK.defaultBlockState());
		addPart(x, y, z,  0.0,   0.92,  1.38, 0.42f, 0.52f, 0.42f, 0, Blocks.GLOWSTONE.defaultBlockState());
		// Saco de regalos atrás
		addPart(x, y, z,  0.0,   0.52, -0.78, 1.05f, 0.90f, 0.90f, 0, TextUtil.block("lime_concrete"));
		addPart(x, y, z, -0.35,  0.88, -0.65, 0.62f, 0.62f, 0.62f, 0, TextUtil.block("yellow_concrete"));
		addPart(x, y, z,  0.38,  0.80, -0.72, 0.56f, 0.56f, 0.56f, 0, TextUtil.block("light_blue_concrete"));

		// Papá Noel sentado al frente del trineo
		addPart(x, y, z,  0.0,  0.65, 0.22, 0.92f, 0.98f, 0.72f, 0, TextUtil.block("red_wool"));
		addPart(x, y, z,  0.0,  0.32, 0.22, 0.98f, 0.20f, 0.76f, 0, Blocks.GOLD_BLOCK.defaultBlockState());
		addPart(x, y, z,  0.0,  1.42, 0.22, 0.66f, 0.66f, 0.66f, 0, TextUtil.block("white_terracotta"));
		addPart(x, y, z,  0.0,  1.22, 0.54, 0.60f, 0.42f, 0.22f, 0, TextUtil.block("white_wool"));
		addPart(x, y, z,  0.0,  1.82, 0.18, 0.72f, 0.20f, 0.72f, 0, TextUtil.block("white_wool"));
		addPart(x, y, z,  0.0,  2.06, 0.08, 0.50f, 0.42f, 0.50f, 0, TextUtil.block("red_concrete"));
		addPart(x, y, z,  0.0,  2.32, -0.05, 0.24f, 0.24f, 0.24f, 0, TextUtil.block("white_wool"));

		// 4 Renos galopando adelante (+4.2 y +7.3)
		addReindeer(-1.05, 4.2, 1, false, x, y, z);
		addReindeer( 1.05, 4.2, 2, false, x, y, z);
		addReindeer(-1.05, 7.3, 3, false, x, y, z);
		addReindeer( 1.05, 7.3, 4, true,  x, y, z); // Rodolfo al frente derecha con nariz roja brillante

		this.bannerUuid = TextUtil.spawnTextBanner(level, x, y + 3.1, z,
			Component.literal("🎅 ¡JO, JO, JO! ¡FELIZ DICIEMBRE!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), TAG);
	}

	private void addReindeer(double r, double f, int phase, boolean rudolph, double x, double y, double z) {
		addPart(x, y, z, r, 0.05, f, 0.58f, 0.58f, 1.38f, phase, Blocks.SPRUCE_WOOD.defaultBlockState());
		addPart(x, y, z, r, 0.62, f + 0.65, 0.44f, 0.54f, 0.54f, phase, TextUtil.block("brown_terracotta"));
		addPart(x, y, z, r, 1.05, f + 0.52, 0.76f, 0.52f, 0.16f, phase, Blocks.DARK_OAK_FENCE.defaultBlockState());
		addPart(x, y, z, r * 0.65, 0.18, f - 1.55, 0.08f, 0.08f, 2.2f, 0, Blocks.GOLD_BLOCK.defaultBlockState());
		if (rudolph) {
			addPart(x, y, z, r, 0.60, f + 0.96, 0.24f, 0.24f, 0.24f, phase, Blocks.REDSTONE_BLOCK.defaultBlockState());
		}
	}

	private void addPart(double x, double y, double z, double lr, double ly, double lf, float sx, float sy, float sz, int phase, BlockState bs) {
		UUID id = TextUtil.spawnBlockDisplay(level, x, y, z, bs, sx, sy, sz, 0f, 0f, 0f, TAG);
		if (id != null) {
			parts.add(new PartDef(id, lr, ly, lf, sx, sy, sz, phase));
		}
	}

	public synchronized void tick(MinecraftServer server) {
		if (!active || server == null || level == null) return;
		List<ServerPlayer> players = overworldPlayers(server);
		if (players.isEmpty()) return;

		ageTicks += 2;
		// Re-centrar suavemente sobre los jugadores online
		double avgX = 0, avgZ = 0, avgY = 0;
		for (ServerPlayer p : players) {
			avgX += p.getX(); avgZ += p.getZ(); avgY += p.getY();
		}
		avgX /= players.size(); avgZ /= players.size(); avgY /= players.size();
		this.centerX += (avgX - this.centerX) * 0.04;
		this.centerZ += (avgZ - this.centerZ) * 0.04;
		this.baseY += (avgY - this.baseY) * 0.04;

		double t = ageTicks * 0.022;
		double cx = centerX + Math.cos(t) * 26.0;
		double cz = centerZ + Math.sin(t) * 20.0;
		double cy = baseY + 18.5 + Math.sin(t * 2.0) * 2.5;
		double vx = -Math.sin(t) * 26.0;
		double vz = Math.cos(t) * 20.0;

		float yawRad = (float) Math.atan2(vx, vz);
		double fx = Math.sin(yawRad), fz = Math.cos(yawRad);
		double rx = Math.cos(yawRad), rz = -Math.sin(yawRad);

		for (PartDef p : parts) {
			Entity ent = level.getEntity(p.uuid());
			if (!(ent instanceof Display d)) continue;
			double gallopBob = p.gallopPhase() > 0 ? Math.sin(ageTicks * 0.35 + p.gallopPhase() * 1.4) * 0.42 : 0.0;
			double px = cx + rx * p.localR() + fx * p.localF();
			double py = cy + p.localY() + gallopBob;
			double pz = cz + rz * p.localR() + fz * p.localF();
			d.setPos(px, py, pz);
			TextUtil.updateDisplayTransform(d, p.sx(), p.sy(), p.sz(), yawRad, 0f, 0f);
		}
		if (bannerUuid != null && level.getEntity(bannerUuid) instanceof Display banner) {
			banner.setPos(cx, cy + 3.2, cz);
		}

		// Estela brillante mágica detrás del trineo
		level.sendParticles(ParticleTypes.END_ROD, cx - fx * 2.2, cy + 0.1, cz - fz * 2.2, 5, 0.5, 0.3, 0.5, 0.02);
		level.sendParticles(ParticleTypes.WAX_ON, cx - fx * 2.6, cy + 0.3, cz - fz * 2.6, 4, 0.6, 0.3, 0.6, 0.02);
		level.sendParticles(ParticleTypes.SNOWFLAKE, cx, cy, cz, 8, 1.8, 0.8, 1.8, 0.02);

		// Soltar regalo en paracaídas cada ~140 ticks (7s), máx 4 simultáneos
		if (ageTicks % 140 == 40 && gifts.size() < 4) {
			dropParachuteGift(cx, cy - 0.5, cz);
		}

		tickGifts(server, players);
	}

	private void dropParachuteGift(double x, double y, double z) {
		int gx = (int) Math.floor(x);
		int gz = (int) Math.floor(z);
		double ty = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, gx, gz);
		BlockState boxBlock = rng.nextBoolean() ? TextUtil.block("red_concrete") : TextUtil.block("lime_concrete");
		UUID boxId = TextUtil.spawnBlockDisplay(level, x, y, z, boxBlock, 0.9f, 0.9f, 0.9f, 0, 0, 0, TAG);
		UUID ribbonId = TextUtil.spawnBlockDisplay(level, x, y, z, Blocks.GOLD_BLOCK.defaultBlockState(), 0.96f, 0.25f, 0.96f, 0, 0, 0, TAG);
		UUID canopyId = TextUtil.spawnBlockDisplay(level, x, y + 1.4, z, TextUtil.block("white_wool"), 1.8f, 0.35f, 1.8f, 0, 0, 0, TAG);
		gifts.add(new ParachuteGift(level, x, y, z, ty, boxId, ribbonId, canopyId, System.currentTimeMillis() + 65_000L));
	}

	private void tickGifts(MinecraftServer server, List<ServerPlayer> players) {
		long now = System.currentTimeMillis();
		Iterator<ParachuteGift> it = gifts.iterator();
		while (it.hasNext()) {
			ParachuteGift g = it.next();
			if (now >= g.expiresAt) {
				discardGiftEntities(g);
				it.remove();
				continue;
			}
			if (!g.landed) {
				g.y -= 0.28;
				if (g.y <= g.targetY + 0.5) {
					g.y = g.targetY + 0.5;
					g.landed = true;
					TextUtil.discardEntity(g.level, g.canopyUuid);
					g.labelUuid = TextUtil.spawnTextBanner(g.level, g.x, g.y + 1.3, g.z,
						Component.literal("🎁 ¡Regalo de Papá Noel! (Acércate)").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), TAG);
					g.level.sendParticles(ParticleTypes.END_ROD, g.x, g.y + 0.5, g.z, 18, 0.6, 0.6, 0.6, 0.06);
					TextUtil.playSoundAll(server, BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.AMETHYST_BLOCK_CHIME), 0.7f, 1.35f);
				} else {
					moveGiftEntity(g.level, g.boxUuid, g.x, g.y, g.z, 0.0f);
					moveGiftEntity(g.level, g.ribbonUuid, g.x, g.y, g.z, 0.0f);
					moveGiftEntity(g.level, g.canopyUuid, g.x, g.y + 1.4, g.z, 0.0f);
					g.level.sendParticles(ParticleTypes.END_ROD, g.x, g.y + 0.4, g.z, 2, 0.2, 0.2, 0.2, 0.01);
				}
			} else {
				float spin = (ageTicks * 0.06f);
				moveGiftEntity(g.level, g.boxUuid, g.x, g.y + Math.sin(ageTicks * 0.1) * 0.12, g.z, spin);
				moveGiftEntity(g.level, g.ribbonUuid, g.x, g.y + Math.sin(ageTicks * 0.1) * 0.12, g.z, spin);
				g.level.sendParticles(ParticleTypes.WAX_ON, g.x, g.y + 0.6, g.z, 2, 0.4, 0.4, 0.4, 0.02);

				for (ServerPlayer p : players) {
					if (p.level() == g.level && p.distanceToSqr(g.x, g.y, g.z) <= 6.76) {
						claimGift(server, p, g);
						discardGiftEntities(g);
						it.remove();
						break;
					}
				}
			}
		}
	}

	private void claimGift(MinecraftServer server, ServerPlayer p, ParachuteGift g) {
		p.giveExperiencePoints(25);
		p.level().sendParticles(ParticleTypes.TOTEM_OF_UNDYING, g.x, g.y + 0.8, g.z, 28, 0.6, 0.7, 0.6, 0.15);
		TextUtil.playSoundPlayer(p, BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.CHEST_OPEN), 0.9f, 1.15f);
		TextUtil.playSoundPlayer(p, BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.PLAYER_LEVELUP), 0.8f, 1.3f);

		String[][] pool = {
			{"minecraft:emerald", "2", "✦ Esmeralda de Aguinaldo"},
			{"minecraft:golden_apple", "1", "🍎 Manzana Dorada de Papá Noel"},
			{"minecraft:diamond", "1", "💎 Diamante Navideño"},
			{"minecraft:firework_rocket", "4", "🎆 Pólvora de Diciembre"},
			{"minecraft:experience_bottle", "3", "✨ Frasco Mágico de Navidad"},
			{"minecraft:amethyst_shard", "4", "🔮 Cristal de Estrella"}
		};
		String[] pick = pool[rng.nextInt(pool.length)];
		Item item = BuiltInRegistries.ITEM.getOptional(Identifier.tryParse(pick[0])).orElse(null);
		if (item != null) {
			ItemStack st = new ItemStack(item, Integer.parseInt(pick[1]));
			st.set(DataComponents.CUSTOM_NAME, Component.literal(pick[2]).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
			st.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("Lanzado desde el trineo de Miscolandia").withStyle(ChatFormatting.GRAY))));
			if (!p.getInventory().add(st)) {
				p.level().addFreshEntity(new ItemEntity(p.level(), p.getX(), p.getY() + 0.5, p.getZ(), st));
			}
		}
		TextUtil.broadcastBadge(server, "Papá Noel", ChatFormatting.GOLD,
			"¡" + p.getGameProfile().name() + " atrapó un regalo caído del trineo (" + pick[2] + " + 25 XP)!", ChatFormatting.WHITE);
	}

	private void moveGiftEntity(ServerLevel lvl, UUID id, double x, double y, double z, float yawRad) {
		if (lvl == null || id == null) return;
		Entity e = lvl.getEntity(id);
		if (e instanceof Display.BlockDisplay bd) {
			bd.setPos(x, y, z);
			if (yawRad != 0f) {
				TextUtil.updateDisplayTransform(bd, 0.9f, 0.9f, 0.9f, yawRad, 0f, 0f);
			}
		}
	}

	private void discardGiftEntities(ParachuteGift g) {
		TextUtil.discardEntity(g.level, g.boxUuid);
		TextUtil.discardEntity(g.level, g.ribbonUuid);
		TextUtil.discardEntity(g.level, g.canopyUuid);
		TextUtil.discardEntity(g.level, g.labelUuid);
	}

	public synchronized void stop(MinecraftServer server) {
		active = false;
		if (level != null) {
			for (PartDef p : parts) TextUtil.discardEntity(level, p.uuid());
			TextUtil.discardEntity(level, bannerUuid);
		}
		for (ParachuteGift g : gifts) discardGiftEntities(g);
		parts.clear();
		gifts.clear();
		bannerUuid = null;
		level = null;
	}

	private static List<ServerPlayer> overworldPlayers(MinecraftServer server) {
		List<ServerPlayer> out = new ArrayList<>();
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (p.level().dimension().identifier().getPath().equals("overworld")) out.add(p);
		}
		return out;
	}
}
