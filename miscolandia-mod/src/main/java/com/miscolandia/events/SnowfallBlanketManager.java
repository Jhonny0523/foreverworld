package com.miscolandia.events;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.miscolandia.config.ModConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Genera nevadas volumétricas 3D y manto real de nieve vanilla (Blocks.SNOW)
 * 100% reversible: recuerda cada bloque puesto para derretirlo limpio después.
 */
public class SnowfallBlanketManager {
	private record SnowKey(String dim, int x, int y, int z) {}

	private static final String STATE_FILE = "temp-snow.json";
	private static final int MAX_TRACKED_SNOW = 3500;

	private static final Set<Block> EXCLUDED_BASES = Set.of(
		Blocks.ICE, Blocks.PACKED_ICE, Blocks.BLUE_ICE, Blocks.FROSTED_ICE,
		Blocks.BARRIER, Blocks.SNOW, Blocks.SNOW_BLOCK, Blocks.POWDER_SNOW,
		Blocks.MAGMA_BLOCK, Blocks.FARMLAND, Blocks.SOUL_SAND, Blocks.SOUL_SOIL,
		Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.ENDER_CHEST,
		Blocks.FURNACE, Blocks.BLAST_FURNACE, Blocks.SMOKER,
		Blocks.CRAFTING_TABLE, Blocks.ANVIL, Blocks.CHIPPED_ANVIL, Blocks.DAMAGED_ANVIL,
		Blocks.ENCHANTING_TABLE, Blocks.HOPPER, Blocks.DISPENSER, Blocks.DROPPER,
		Blocks.OBSERVER, Blocks.PISTON, Blocks.STICKY_PISTON, Blocks.MOVING_PISTON,
		Blocks.SLIME_BLOCK, Blocks.HONEY_BLOCK, Blocks.TNT,
		Blocks.WATER, Blocks.LAVA, Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE
	);

	private final ModConfig cfg;
	private final Random rng = new Random();
	private final LinkedHashSet<SnowKey> placedSnow = new LinkedHashSet<>();
	private boolean melting = false;
	private boolean dirty = false;
	private int tickCount = 0;

	public SnowfallBlanketManager(ModConfig cfg) {
		this.cfg = cfg;
		loadState();
	}

	public synchronized void burstNow(MinecraftServer server, int perPlayer, int radius) {
		if (server == null) return;
		this.melting = false;
		placeBatch(server, perPlayer, radius);
		saveStateIfDirty();
	}

	public synchronized void startMelting() {
		if (!placedSnow.isEmpty()) {
			this.melting = true;
		}
	}

	public synchronized int trackedCount() {
		return placedSnow.size();
	}

	public void onServerTick(MinecraftServer server, boolean activeSnowing, boolean heavyEventSnow) {
		if (server == null) return;
		tickCount++;

		// Partículas densas de nevada (cada 2 ticks = 10 FPS) alrededor de TODOS los jugadores online
		if (activeSnowing && tickCount % 2 == 0) {
			int snowCount = heavyEventSnow ? 38 : 16;
			int ashCount = heavyEventSnow ? 10 : 4;
			for (ServerPlayer p : server.getPlayerList().getPlayers()) {
				if (!p.level().dimension().identifier().getPath().equals("overworld")) continue;
				p.level().sendParticles(ParticleTypes.SNOWFLAKE, p.getX(), p.getY() + 6.5, p.getZ(), snowCount, 12.0, 5.5, 12.0, 0.02);
				p.level().sendParticles(ParticleTypes.WHITE_ASH, p.getX(), p.getY() + 5.5, p.getZ(), ashCount, 10.0, 4.0, 10.0, 0.01);
			}
		}

		if (tickCount % 10 != 0) return;

		synchronized (this) {
			if (activeSnowing) {
				this.melting = false;
				if (tickCount % 20 == 0 && placedSnow.size() < MAX_TRACKED_SNOW) {
					placeBatch(server, heavyEventSnow ? 42 : 20, 34);
				}
			} else if (melting && !placedSnow.isEmpty()) {
				meltBatch(server, 90);
			}
			if (dirty && tickCount % 100 == 0) {
				saveStateIfDirty();
			}
		}
	}

	public synchronized void saveOnShutdown() {
		saveStateIfDirty();
	}

	private void placeBatch(MinecraftServer server, int perPlayer, int radius) {
		ServerLevel overworld = server.overworld();
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (placedSnow.size() >= MAX_TRACKED_SNOW) break;
			if (!p.level().dimension().identifier().getPath().equals("overworld")) continue;
			int px = (int) Math.floor(p.getX());
			int pz = (int) Math.floor(p.getZ());
			for (int i = 0; i < perPlayer && placedSnow.size() < MAX_TRACKED_SNOW; i++) {
				int x = px + rng.nextInt(radius * 2 + 1) - radius;
				int z = pz + rng.nextInt(radius * 2 + 1) - radius;
				int y = overworld.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
				BlockPos pos = new BlockPos(x, y, z);
				if (!overworld.getBlockState(pos).isAir()) continue;
				BlockPos below = pos.below();
				BlockState belowState = overworld.getBlockState(below);
				if (EXCLUDED_BASES.contains(belowState.getBlock())) continue;
				if (!belowState.isFaceSturdy(overworld, below, Direction.UP)) continue;
				// Respetar zonas iluminadas (antorchas, faroles, hornos encendidos) para efecto natural
				if (overworld.getBrightness(LightLayer.BLOCK, pos) >= 10) continue;

				overworld.setBlock(pos, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 1), 3);
				placedSnow.add(new SnowKey("overworld", x, y, z));
				dirty = true;
			}
		}
	}

	private void meltBatch(MinecraftServer server, int maxCount) {
		ServerLevel overworld = server.overworld();
		Iterator<SnowKey> it = placedSnow.iterator();
		int removed = 0;
		while (it.hasNext() && removed < maxCount) {
			SnowKey k = it.next();
			it.remove();
			dirty = true;
			removed++;
			BlockPos pos = new BlockPos(k.x(), k.y(), k.z());
			if (overworld.isLoaded(pos) && overworld.getBlockState(pos).is(Blocks.SNOW)) {
				overworld.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
				if (removed % 6 == 0) {
					overworld.sendParticles(ParticleTypes.CLOUD, k.x() + 0.5, k.y() + 0.15, k.z() + 0.5, 1, 0.15, 0.05, 0.15, 0.005);
				}
			}
		}
		if (placedSnow.isEmpty()) {
			melting = false;
			saveStateIfDirty();
		}
	}

	private void loadState() {
		JsonObject obj = cfg.readStateJson(STATE_FILE);
		if (obj.has("items") && obj.get("items").isJsonArray()) {
			for (JsonElement el : obj.getAsJsonArray("items")) {
				if (!el.isJsonObject()) continue;
				JsonObject o = el.getAsJsonObject();
				placedSnow.add(new SnowKey(
					o.has("dim") ? o.get("dim").getAsString() : "overworld",
					o.has("x") ? o.get("x").getAsInt() : 0,
					o.has("y") ? o.get("y").getAsInt() : 64,
					o.has("z") ? o.get("z").getAsInt() : 0
				));
			}
		}
	}

	private void saveStateIfDirty() {
		if (!dirty) return;
		dirty = false;
		JsonObject obj = new JsonObject();
		JsonArray arr = new JsonArray();
		for (SnowKey k : placedSnow) {
			JsonObject item = new JsonObject();
			item.addProperty("dim", k.dim());
			item.addProperty("x", k.x());
			item.addProperty("y", k.y());
			item.addProperty("z", k.z());
			arr.add(item);
		}
		obj.add("items", arr);
		cfg.writeStateJson(STATE_FILE, obj);
	}
}
