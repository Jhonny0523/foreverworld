package com.miscolandia.events;

import com.google.gson.JsonObject;
import com.miscolandia.config.ModConfig;
import com.miscolandia.holidays.HolidayCalendar;
import com.miscolandia.supabase.SupabaseService;
import com.miscolandia.util.TextUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

public class EventEngine {
	public record EventDef(
		String id,
		String name,
		int minEra,
		int weight,
		int durationMin,
		int tickSec,
		String phase, // "any", "day", "night", "manual"
		String desc,
		BossEvent.BossBarColor barColor,
		ChatFormatting textColor
	) {}

	public static final List<EventDef> CATALOG = List.of(
		new EventDef("luna_sangre", "Luna de Sangre", 1, 10, 4, 25, "night",
			"La noche se tiñe de carmesí: hordas sin drops, rayos teatrales y polvo escarlata.", BossEvent.BossBarColor.RED, ChatFormatting.RED),
		new EventDef("lluvia_estrellas", "Lluvia de Estrellas", 1, 10, 3, 15, "night",
			"Estelas de luz, fuegos artificiales y bendición nocturna (Suerte + Visión Nocturna).", BossEvent.BossBarColor.BLUE, ChatFormatting.AQUA),
		new EventDef("tormenta_arcana", "Tormenta Arcana", 1, 9, 3, 20, "any",
			"Relámpagos visuales, vórtices arcanos y ráfagas de Velocidad + Prisa.", BossEvent.BossBarColor.PURPLE, ChatFormatting.LIGHT_PURPLE),
		new EventDef("niebla_ancestral", "Niebla Ancestral", 1, 8, 3, 25, "night",
			"Bruma espesa alrededor de los viajeros con centinelas antiguos (sin drops).", BossEvent.BossBarColor.WHITE, ChatFormatting.GRAY),
		new EventDef("bendicion_cosecha", "Bendición de la Tierra", 1, 9, 3, 10, "day",
			"Partículas esmeralda aceleran suavemente los cultivos cercanos a los jugadores.", BossEvent.BossBarColor.GREEN, ChatFormatting.GREEN),
		new EventDef("marea_brava", "Marea Brava", 1, 8, 3, 15, "any",
			"Espuma oceánica y gracia del delfín + respiración acuática para navegantes.", BossEvent.BossBarColor.BLUE, ChatFormatting.DARK_AQUA),
		new EventDef("fiebre_minera", "Veta Resonante", 1, 9, 3, 15, "any",
			"Chispas bajo tierra (Y < 45): Prisa Minera II y Visión Nocturna para mineros.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("eclipse_sombras", "Eclipse de Sombras", 3, 6, 4, 25, "night",
			"Almas de sculk, penumbra intermitente y guardianes sombríos sin drops.", BossEvent.BossBarColor.PURPLE, ChatFormatting.DARK_PURPLE),
		new EventDef("carnaval_miscolandia", "Carnaval de Miscolandia", 1, 7, 2, 12, "any",
			"Fanfarria musical, pirotecnia multicolor y alegría compartida.", BossEvent.BossBarColor.PINK, ChatFormatting.GOLD),
		new EventDef("furia_pregonero", "La Furia del Pregonero", 99, 0, 3, 30, "manual",
			"El Pregonero se hartó de que lo ignoren y mandó cobradores de plaza (sin drops).", BossEvent.BossBarColor.PINK, ChatFormatting.LIGHT_PURPLE)
	);

	private static final String EVENT_TAG = "fw_evento";
	private static final int MAX_ALIVE_EVENT_MOBS = 120;
	private static final int[][] RING = {{11, 4}, {-10, 8}, {6, -11}, {-9, -9}, {12, -3}, {-12, 2}, {3, 12}, {-4, -12}};

	private final ModConfig cfg;
	private final SupabaseService supa;
	private final Random rng = new Random();

	private MinecraftServer server;
	private int tickCounter = 0;
	private EventDef activeEvent;
	private long activeStartedAt;
	private long activeEndsAt;
	private long lastEventEndedAt;
	private long lastWaveAt;
	private String lastCheckedSlotKey = "";
	private ServerBossEvent bossBar;

	public EventEngine(ModConfig cfg, SupabaseService supa) {
		this.cfg = cfg;
		this.supa = supa;
	}

	public void onServerTick(MinecraftServer srv) {
		this.server = srv;
		tickCounter++;
		if (tickCounter % 20 != 0) return; // 1 check per second

		long now = System.currentTimeMillis();
		if (activeEvent != null) {
			long totalMs = Math.max(1000L, activeEndsAt - activeStartedAt);
			long remMs = Math.max(0L, activeEndsAt - now);
			if (bossBar != null) {
				bossBar.setProgress((float) remMs / (float) totalMs);
				long secs = Math.max(0L, remMs / 1000L);
				bossBar.setName(Component.literal("✦ " + activeEvent.name() + " · " + formatMmSs(secs))
					.withStyle(activeEvent.textColor()));
				syncBossBarPlayers();
			}
			if (now >= activeEndsAt) {
				stopActiveEvent(true);
				return;
			}
			if (now - lastWaveAt >= activeEvent.tickSec() * 1000L) {
				lastWaveAt = now;
				runEventWave(activeEvent);
			}
			return;
		}

		if (!cfg.eventsEnabled || srv.getPlayerList().getPlayerCount() == 0) return;
		if ((now - lastEventEndedAt) < cfg.eventMinGapMinutes * 60_000L) return;

		maybeScheduleDynamicSlot(now);
	}

	public void onPlayerJoin(ServerPlayer p) {
		if (bossBar != null && activeEvent != null) {
			bossBar.addPlayer(p);
		}
	}

	public void onPlayerLeave(ServerPlayer p) {
		if (bossBar != null) bossBar.removePlayer(p);
	}

	public void shutdown() {
		if (activeEvent != null) stopActiveEvent(false);
	}

	private void maybeScheduleDynamicSlot(long now) {
		ZonedDateTime co = Instant.ofEpochMilli(now).atZone(ZoneOffset.ofHours(-5));
		int slotMin = Math.max(5, cfg.eventSlotMinutes);
		int minuteOfDay = co.getHour() * 60 + co.getMinute();
		int slotIdx = minuteOfDay / slotMin;
		String slotKey = co.toLocalDate() + "#" + slotIdx;
		if (slotKey.equals(lastCheckedSlotKey)) return;

		byte[] hash = sha256(cfg.worldId + "|" + slotKey);
		int roll = ((hash[0] & 0xFF) * 100) / 256;
		int triggerMinInSlot = (hash[1] & 0xFF) % slotMin;
		int minIntoSlot = minuteOfDay % slotMin;
		if (minIntoSlot < triggerMinInSlot) return;

		lastCheckedSlotKey = slotKey;
		if (roll >= cfg.eventChancePct) return;

		int eraIdx = currentEraIndex();
		boolean isNight = server.overworld().isDarkOutside();
		List<EventDef> pool = CATALOG.stream()
			.filter(e -> !"manual".equals(e.phase()) && e.weight() > 0 && eraIdx >= e.minEra())
			.filter(e -> "any".equals(e.phase()) || (isNight ? "night".equals(e.phase()) : "day".equals(e.phase())))
			.toList();
		if (pool.isEmpty()) return;

		int totalW = pool.stream().mapToInt(EventDef::weight).sum();
		int pick = (((hash[2] & 0xFF) << 8) | (hash[3] & 0xFF)) % Math.max(1, totalW);
		EventDef chosen = pool.get(0);
		int acc = 0;
		for (EventDef e : pool) {
			acc += e.weight();
			if (pick < acc) { chosen = e; break; }
		}
		startEvent(chosen);
	}

	public synchronized String startEventById(String id) {
		EventDef def = CATALOG.stream().filter(e -> e.id().equalsIgnoreCase(id)).findFirst().orElse(null);
		if (def == null) return "Evento desconocido: " + id;
		if (activeEvent != null) stopActiveEvent(false);
		startEvent(def);
		return "Evento iniciado: " + def.name();
	}

	public synchronized void startEvent(EventDef def) {
		if (server == null) return;
		this.activeEvent = def;
		this.activeStartedAt = System.currentTimeMillis();
		this.activeEndsAt = activeStartedAt + Math.max(1, def.durationMin()) * 60_000L;
		this.lastWaveAt = activeStartedAt;

		bossBar = new ServerBossEvent(
			UUID.randomUUID(),
			Component.literal("✦ " + def.name()).withStyle(def.textColor()),
			def.barColor(),
			BossEvent.BossBarOverlay.PROGRESS
		);
		bossBar.setProgress(1.0f);
		syncBossBarPlayers();

		supa.setActiveEventLabel(def.name());
		supa.pushFeed("Evento iniciado: " + def.name());

		String sub = def.id().equals("carnaval_miscolandia") && !HolidayCalendar.activeNow().isEmpty()
			? "¡Edición " + HolidayCalendar.activeNow().get(0).name() + "!"
			: TextUtil.truncate(def.desc(), 70);
		TextUtil.broadcastTitle(server, "✦ " + def.name().toUpperCase(), def.textColor(), sub, ChatFormatting.GRAY, 10, 70, 20);
		TextUtil.broadcastBadge(server, "Evento", def.textColor(), def.name() + ": " + def.desc(), ChatFormatting.WHITE);
		TextUtil.playSoundAll(server, "minecraft:entity.wither.spawn", 0.5f, 1.3f);

		runEventWave(def);
	}

	public synchronized boolean stopActiveEvent(boolean announce) {
		if (activeEvent == null) return false;
		EventDef prev = activeEvent;
		activeEvent = null;
		lastEventEndedAt = System.currentTimeMillis();
		supa.setActiveEventLabel(null);
		if (bossBar != null) {
			bossBar.removeAllPlayers();
			bossBar = null;
		}
		cleanupEventMobs();
		if (announce && server != null) {
			TextUtil.broadcastBadge(server, "Evento", prev.textColor(), prev.name() + " ha terminado.", ChatFormatting.GRAY);
		}
		return true;
	}

	private void runEventWave(EventDef def) {
		if (server == null) return;
		int era = currentEraIndex();
		List<ServerPlayer> survivalPlayers = survivalPlayers();
		if (survivalPlayers.isEmpty()) return;

		switch (def.id()) {
			case "luna_sangre" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.CRIMSON_SPORE, p.getX(), p.getY() + 1.5, p.getZ(), 30, 5, 2, 5, 0.03);
					p.level().sendParticles(ParticleTypes.ASH, p.getX(), p.getY() + 1.5, p.getZ(), 20, 5, 2, 5, 0.02);
					if (rng.nextInt(3) == 0) spawnVisualLightningNear(p, 16);
				}
				spawnEventHorde(survivalPlayers, era, List.of("zombie", "husk", "skeleton", "creeper"), 2);
			}
			case "lluvia_estrellas" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.END_ROD, p.getX(), p.getY() + 4.0, p.getZ(), 28, 6, 2, 6, 0.05);
					p.addEffect(new MobEffectInstance(MobEffects.LUCK, 25 * 20, 0, false, true));
					p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 25 * 20, 0, false, true));
				}
				TextUtil.spawnCelebrationFireworks(server, 2, new int[]{0x55FFFF, 0xFFD700, 0xFFFFFF});
			}
			case "tormenta_arcana" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.ENCHANT, p.getX(), p.getY() + 1.2, p.getZ(), 30, 3, 1.5, 3, 0.2);
					p.level().sendParticles(ParticleTypes.PORTAL, p.getX(), p.getY() + 1.0, p.getZ(), 20, 2, 1.0, 2, 0.1);
					p.addEffect(new MobEffectInstance(MobEffects.SPEED, 25 * 20, 0, false, true));
					p.addEffect(new MobEffectInstance(MobEffects.HASTE, 25 * 20, 0, false, true));
					if (rng.nextBoolean()) spawnVisualLightningNear(p, 18);
				}
			}
			case "niebla_ancestral" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, p.getX(), p.getY() + 0.5, p.getZ(), 25, 6, 1, 6, 0.01);
				}
				spawnEventHorde(survivalPlayers, era, List.of("skeleton", "stray", "zombie"), 1);
			}
			case "bendicion_cosecha" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, p.getX(), p.getY() + 1.0, p.getZ(), 18, 4, 1, 4, 0.02);
					boostNearbyCrops(p);
				}
			}
			case "marea_brava" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.SPLASH, p.getX(), p.getY() + 1.0, p.getZ(), 24, 3, 1, 3, 0.1);
					p.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE, 22 * 20, 0, false, true));
					p.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, 22 * 20, 0, false, true));
				}
			}
			case "fiebre_minera" -> {
				for (ServerPlayer p : survivalPlayers) {
					if (p.getY() < 45) {
						p.level().sendParticles(ParticleTypes.ELECTRIC_SPARK, p.getX(), p.getY() + 1.0, p.getZ(), 20, 2.5, 1.5, 2.5, 0.05);
						p.addEffect(new MobEffectInstance(MobEffects.HASTE, 22 * 20, 1, false, true));
						p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 22 * 20, 0, false, true));
					}
				}
			}
			case "eclipse_sombras" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.SCULK_SOUL, p.getX(), p.getY() + 1.5, p.getZ(), 18, 4, 1.5, 4, 0.03);
					if (rng.nextInt(3) == 0) p.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 6 * 20, 0, false, true));
				}
				spawnEventHorde(survivalPlayers, era, List.of("skeleton", "bogged", "witch", "enderman"), 2);
			}
			case "carnaval_miscolandia" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.addEffect(new MobEffectInstance(MobEffects.SPEED, 18 * 20, 0, false, true));
					p.addEffect(new MobEffectInstance(MobEffects.JUMP_BOOST, 18 * 20, 0, false, true));
					p.addEffect(new MobEffectInstance(MobEffects.LUCK, 20 * 20, 0, false, true));
				}
				TextUtil.playSoundAll(server, "minecraft:block.note_block.chime", 0.9f, rng.nextBoolean() ? 1.25f : 1.0f);
				TextUtil.spawnCelebrationFireworks(server, 3, new int[]{0xFFD700, 0x00FF88, 0xFF55FF, 0x55FFFF});
			}
			case "furia_pregonero" -> {
				spawnEventHorde(survivalPlayers, Math.max(2, era), List.of("zombie", "pillager", "skeleton"), 2);
			}
			default -> {}
		}
	}

	private void boostNearbyCrops(ServerPlayer p) {
		ServerLevel lvl = p.level();
		BlockPos center = p.blockPosition();
		for (int i = 0; i < 8; i++) {
			int dx = rng.nextInt(13) - 6;
			int dz = rng.nextInt(13) - 6;
			int dy = rng.nextInt(5) - 2;
			BlockPos bp = center.offset(dx, dy, dz);
			BlockState bs = lvl.getBlockState(bp);
			if (bs.getBlock() instanceof CropBlock crop) {
				crop.growCrops(lvl, bp, bs);
			}
		}
	}

	private void spawnVisualLightningNear(ServerPlayer p, int radius) {
		ServerLevel lvl = p.level();
		int x = (int) Math.floor(p.getX()) + rng.nextInt(radius * 2 + 1) - radius;
		int z = (int) Math.floor(p.getZ()) + rng.nextInt(radius * 2 + 1) - radius;
		int y = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
		EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace("lightning_bolt")).orElse(null);
		if (type != null && type.create(lvl, EntitySpawnReason.EVENT) instanceof LightningBolt bolt) {
			bolt.setPos(x + 0.5, y, z + 0.5);
			bolt.setVisualOnly(true);
			lvl.addFreshEntity(bolt);
		}
	}

	private void spawnEventHorde(List<ServerPlayer> players, int era, List<String> mobPool, int perPlayerCount) {
		if (countAliveEventMobs() >= MAX_ALIVE_EVENT_MOBS) return;
		for (ServerPlayer p : players) {
			ServerLevel lvl = p.level();
			if (!lvl.dimension().identifier().getPath().equals("overworld")) continue;
			for (int i = 0; i < perPlayerCount; i++) {
				int[] spot = RING[(i + rng.nextInt(RING.length)) % RING.length];
				int sx = (int) Math.floor(p.getX()) + spot[0];
				int sz = (int) Math.floor(p.getZ()) + spot[1];
				int sy = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sx, sz);
				BlockPos floor = new BlockPos(sx, sy - 1, sz);
				if (!lvl.getBlockState(floor).isSolid()) continue;

				String mobId = mobPool.get(rng.nextInt(mobPool.size()));
				Identifier id = Identifier.tryParse("minecraft:" + mobId);
				EntityType<?> type = id == null ? null : BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
				if (type == null) continue;
				Entity ent = type.create(lvl, EntitySpawnReason.EVENT);
				if (!(ent instanceof Mob mob)) continue;
				mob.setPos(sx + 0.5, sy, sz + 0.5);
				mob.addTag(EVENT_TAG);
				equipZeroDropGear(mob, mobId, era);
				lvl.addFreshEntity(mob);
			}
		}
	}

	private void equipZeroDropGear(Mob mob, String mobId, int era) {
		setZeroDropItem(mob, EquipmentSlot.HEAD, era >= 3 ? "minecraft:iron_helmet" : "minecraft:chainmail_helmet");
		if (mobId.equals("skeleton") || mobId.equals("stray") || mobId.equals("bogged")) {
			setZeroDropItem(mob, EquipmentSlot.MAINHAND, "minecraft:bow");
		} else if (mobId.equals("pillager")) {
			setZeroDropItem(mob, EquipmentSlot.MAINHAND, "minecraft:crossbow");
		} else if (mobId.equals("zombie") || mobId.equals("husk")) {
			setZeroDropItem(mob, EquipmentSlot.MAINHAND, era >= 2 ? "minecraft:iron_sword" : "minecraft:stone_sword");
		}
		mob.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 300 * 20, 0, false, false));
	}

	private void setZeroDropItem(Mob mob, EquipmentSlot slot, String itemId) {
		Identifier id = Identifier.tryParse(itemId);
		Item item = id == null ? null : BuiltInRegistries.ITEM.getOptional(id).orElse(null);
		if (item == null) return;
		mob.setItemSlot(slot, new ItemStack(item));
		mob.setDropChance(slot, 0.0f);
	}

	private int countAliveEventMobs() {
		if (server == null) return 0;
		int count = 0;
		for (ServerLevel lvl : server.getAllLevels()) {
			for (Entity e : lvl.getAllEntities()) {
				if (e.entityTags().contains(EVENT_TAG)) count++;
			}
		}
		return count;
	}

	private void cleanupEventMobs() {
		if (server == null) return;
		for (ServerLevel lvl : server.getAllLevels()) {
			List<Entity> toRemove = new ArrayList<>();
			for (Entity e : lvl.getAllEntities()) {
				if (e.entityTags().contains(EVENT_TAG) && !(e instanceof ServerPlayer)) {
					toRemove.add(e);
				}
			}
			toRemove.forEach(Entity::discard);
		}
	}

	private void syncBossBarPlayers() {
		if (server == null || bossBar == null) return;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (!bossBar.getPlayers().contains(p)) bossBar.addPlayer(p);
		}
	}

	private List<ServerPlayer> survivalPlayers() {
		List<ServerPlayer> out = new ArrayList<>();
		if (server == null) return out;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			GameType gm = p.gameMode.getGameModeForPlayer();
			if (gm != GameType.CREATIVE && gm != GameType.SPECTATOR) out.add(p);
		}
		return out;
	}

	private int currentEraIndex() {
		JsonObject row = supa.fetchWorld(false);
		if (row == null || !row.has("state")) return 1;
		return supa.getCurrentEra(row.getAsJsonObject("state")).index();
	}

	public String statusText() {
		if (activeEvent != null) {
			long rem = Math.max(0L, (activeEndsAt - System.currentTimeMillis()) / 1000L);
			return "Evento activo: " + activeEvent.name() + " (quedan " + formatMmSs(rem) + ")";
		}
		return cfg.eventsEnabled
			? "Sin evento activo ahora (clave dinámica cada " + cfg.eventSlotMinutes + "m, prob " + cfg.eventChancePct + "%)."
			: "Eventos espontáneos pausados.";
	}

	private static String formatMmSs(long secs) {
		return (secs / 60) + ":" + String.format("%02d", secs % 60);
	}

	private static byte[] sha256(String s) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
		} catch (Exception e) {
			return new byte[]{0, 0, 0, 0};
		}
	}
}
