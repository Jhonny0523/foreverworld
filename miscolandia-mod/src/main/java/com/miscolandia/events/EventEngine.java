package com.miscolandia.events;

import com.google.gson.JsonObject;
import com.miscolandia.config.ModConfig;
import com.miscolandia.holidays.HolidayCalendar;
import com.miscolandia.supabase.SupabaseService;
import com.miscolandia.util.TextUtil;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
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
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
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
import java.util.Iterator;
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

	private static class Meteor {
		final ServerLevel level;
		double x, y, z;
		final double vx, vy, vz, targetY;
		int life = 0;

		Meteor(ServerLevel level, double x, double y, double z, double vx, double vy, double vz, double targetY) {
			this.level = level;
			this.x = x; this.y = y; this.z = z;
			this.vx = vx; this.vy = vy; this.vz = vz;
			this.targetY = targetY;
		}
	}

	private static class StarBeacon {
		final ServerLevel level;
		final double x, y, z;
		final UUID displayUuid;
		long expiresAt;

		StarBeacon(ServerLevel level, double x, double y, double z, UUID displayUuid, long expiresAt) {
			this.level = level;
			this.x = x; this.y = y; this.z = z;
			this.displayUuid = displayUuid;
			this.expiresAt = expiresAt;
		}
	}

	private static class ArcaneRift {
		final ServerLevel level;
		final double x, y, z;
		long expiresAt;

		ArcaneRift(ServerLevel level, double x, double y, double z, long expiresAt) {
			this.level = level;
			this.x = x; this.y = y; this.z = z;
			this.expiresAt = expiresAt;
		}
	}

	public static final List<EventDef> CATALOG = List.of(
		new EventDef("lluvia_meteoros", "Lluvia de Meteoros Celestiales", 1, 10, 3, 12, "night",
			"Meteoros incandescentes surcan el cielo, impactan sin destruir bloques y dejan Fragmentos Estelares reclamables.", BossEvent.BossBarColor.BLUE, ChatFormatting.AQUA),
		new EventDef("aurora_boreal", "Aurora Boreal", 1, 9, 3, 15, "night",
			"Cintas de luz verde, cian y violeta flotan en lo alto con acordes de amatista y bendición nocturna.", BossEvent.BossBarColor.GREEN, ChatFormatting.GREEN),
		new EventDef("luna_sangre", "Luna de Sangre: Asedio Carmesí", 1, 9, 4, 22, "night",
			"Niebla carmesí, rayos visuales y un Heraldo gigante de la Luna Carmesí (equipo sin drops).", BossEvent.BossBarColor.RED, ChatFormatting.RED),
		new EventDef("tormenta_arcana", "Tormenta Arcana", 1, 9, 3, 16, "any",
			"Hélices arcanas, relámpagos en el horizonte y Grietas de energía que otorgan Velocidad + Prisa.", BossEvent.BossBarColor.PURPLE, ChatFormatting.LIGHT_PURPLE),
		new EventDef("caravana_mercader", "Caravana del Mercader Errante", 1, 8, 4, 20, "day",
			"Un Mercader ceremonial con sus llamas aparece cerca de un viajero con aura dorada y coordenadas vivas.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("veta_resonante", "Veta Resonante Subterránea", 1, 9, 3, 10, "any",
			"Chispas bajo tierra (Y < 50) señalan vetas de mineral cercanas y otorgan Prisa Minera II.", BossEvent.BossBarColor.YELLOW, ChatFormatting.GOLD),
		new EventDef("bendicion_cosecha", "Bendición de la Tierra", 1, 9, 3, 10, "day",
			"Espirales de cerezo y energía esmeralda maduran suavemente cultivos cercanos.", BossEvent.BossBarColor.GREEN, ChatFormatting.GREEN),
		new EventDef("eclipse_sombras", "Eclipse de Sombras", 3, 6, 4, 22, "night",
			"Penumbra de sculk, oscuridad breve y el Espectro del Eclipse (mini-jefe sin drops).", BossEvent.BossBarColor.PURPLE, ChatFormatting.DARK_PURPLE),
		new EventDef("marea_brava", "Marea Brava & Canto del Océano", 1, 7, 3, 14, "any",
			"Géiseres marinos, burbujas náuticas, Gracia del Delfín y Respiración Acuática.", BossEvent.BossBarColor.BLUE, ChatFormatting.DARK_AQUA),
		new EventDef("niebla_ancestral", "Niebla Ancestral", 1, 8, 3, 22, "night",
			"Bruma densa alrededor de los jugadores con arqueros espectrales (equipo sin drops).", BossEvent.BossBarColor.WHITE, ChatFormatting.GRAY),
		new EventDef("carnaval_miscolandia", "Carnaval de Miscolandia", 1, 8, 2, 10, "any",
			"Coreografía de fuegos artificiales, lluvia de pétalos de cerezo, campanas festivas y Suerte.", BossEvent.BossBarColor.PINK, ChatFormatting.GOLD),
		new EventDef("furia_pregonero", "La Furia del Pregonero", 99, 0, 3, 25, "manual",
			"El Pregonero se cansó de que lo ignoren y mandó al Pregonero Furioso con sus cobradores (sin drops).", BossEvent.BossBarColor.PINK, ChatFormatting.LIGHT_PURPLE)
	);

	private static final Map<String, String> ALIASES = Map.of(
		"lluvia_estrellas", "lluvia_meteoros",
		"fiebre_minera", "veta_resonante",
		"aurora", "aurora_boreal",
		"caravana", "caravana_mercader",
		"meteoros", "lluvia_meteoros"
	);

	private static final String EVENT_TAG = "fw_evento";
	private static final String BOSS_TAG = "fw_boss";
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
	private String bossBarNote = "";

	private final List<Meteor> meteors = new ArrayList<>();
	private final List<StarBeacon> beacons = new ArrayList<>();
	private final List<ArcaneRift> rifts = new ArrayList<>();
	private boolean bossSpawnedForCurrentEvent = false;

	public EventEngine(ModConfig cfg, SupabaseService supa) {
		this.cfg = cfg;
		this.supa = supa;
	}

	public void registerHooks() {
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (!entity.entityTags().contains(BOSS_TAG) || !(entity.level() instanceof ServerLevel lvl)) return;
			String title = entity.getCustomName() != null ? entity.getCustomName().getString() : "Jefe de Evento";
			lvl.addFreshEntity(new ExperienceOrb(lvl, entity.getX(), entity.getY() + 0.5, entity.getZ(), 45));
			lvl.sendParticles(ParticleTypes.EXPLOSION_EMITTER, entity.getX(), entity.getY() + 1.0, entity.getZ(), 1, 0, 0, 0, 0);
			lvl.playSound(null, entity.getX(), entity.getY(), entity.getZ(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.HOSTILE, 0.9f, 1.1f);
			if (server != null) {
				TextUtil.broadcastBadge(server, "Evento", ChatFormatting.GOLD, "¡" + title + " ha caído! +XP compartida.", ChatFormatting.WHITE);
			}
		});
	}

	public void onServerTick(MinecraftServer srv) {
		this.server = srv;
		tickCounter++;

		// 10 FPS coreografía visual/física cuando hay evento activo
		if (activeEvent != null && tickCounter % 2 == 0) {
			runFrameEffects(activeEvent, tickCounter);
		}

		if (tickCounter % 20 != 0) return;

		long now = System.currentTimeMillis();
		if (activeEvent != null) {
			long totalMs = Math.max(1000L, activeEndsAt - activeStartedAt);
			long remMs = Math.max(0L, activeEndsAt - now);
			if (bossBar != null) {
				bossBar.setProgress((float) remMs / (float) totalMs);
				long secs = Math.max(0L, remMs / 1000L);
				String extra = bossBarNote.isBlank() ? "" : " · " + bossBarNote;
				bossBar.setName(Component.literal("✦ " + activeEvent.name() + " · " + formatMmSs(secs) + extra)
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
		if (bossBar != null && activeEvent != null) bossBar.addPlayer(p);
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

	public synchronized String startEventById(String rawId) {
		String id = ALIASES.getOrDefault(rawId == null ? "" : rawId.toLowerCase(), rawId == null ? "" : rawId.toLowerCase());
		EventDef def = CATALOG.stream().filter(e -> e.id().equalsIgnoreCase(id)).findFirst().orElse(null);
		if (def == null) return "Evento desconocido: " + rawId;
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
		this.bossSpawnedForCurrentEvent = false;
		this.bossBarNote = "";
		this.meteors.clear();
		this.beacons.clear();
		this.rifts.clear();

		bossBar = new ServerBossEvent(
			UUID.randomUUID(),
			Component.literal("✦ " + def.name()).withStyle(def.textColor()),
			def.barColor(),
			BossEvent.BossBarOverlay.PROGRESS
		);
		if (def.id().equals("luna_sangre") || def.id().equals("eclipse_sombras")) {
			bossBar.setDarkenScreen(true);
			bossBar.setCreateWorldFog(true);
		} else if (def.id().equals("niebla_ancestral")) {
			bossBar.setCreateWorldFog(true);
		}
		bossBar.setProgress(1.0f);
		syncBossBarPlayers();

		supa.setActiveEventLabel(def.name());
		supa.pushFeed("Evento iniciado: " + def.name());

		String sub = def.id().equals("carnaval_miscolandia") && !HolidayCalendar.activeNow().isEmpty()
			? "¡Edición " + HolidayCalendar.activeNow().get(0).name() + "!"
			: TextUtil.truncate(def.desc(), 70);
		TextUtil.broadcastTitle(server, "✦ " + def.name().toUpperCase(), def.textColor(), sub, ChatFormatting.GRAY, 10, 75, 20);
		TextUtil.broadcastBadge(server, "Evento", def.textColor(), def.name() + ": " + def.desc(), ChatFormatting.WHITE);
		TextUtil.playSoundAll(server, "minecraft:block.beacon.activate", 0.7f, 1.15f);

		if (def.id().equals("caravana_mercader")) {
			spawnCaravan();
		}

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
		meteors.clear();
		beacons.clear();
		rifts.clear();
		cleanupEventEntities();
		if (announce && server != null) {
			TextUtil.broadcastBadge(server, "Evento", prev.textColor(), prev.name() + " ha terminado.", ChatFormatting.GRAY);
		}
		return true;
	}

	/**
	 * Coreografia a 10 FPS (cada 2 ticks): meteoros, estelas, aurora 3D, vortices y reclamo de fragmentos/grietas.
	 */
	private void runFrameEffects(EventDef def, int tick) {
		long now = System.currentTimeMillis();
		List<ServerPlayer> players = survivalPlayers();

		// Avanzar meteoros en vuelo
		if (!meteors.isEmpty()) {
			Iterator<Meteor> it = meteors.iterator();
			while (it.hasNext()) {
				Meteor m = it.next();
				m.x += m.vx;
				m.y += m.vy;
				m.z += m.vz;
				m.life++;
				m.level.sendParticles(ParticleTypes.FLAME, m.x, m.y, m.z, 6, 0.25, 0.25, 0.25, 0.02);
				m.level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, m.x, m.y + 0.3, m.z, 3, 0.15, 0.15, 0.15, 0.01);
				m.level.sendParticles(ParticleTypes.END_ROD, m.x, m.y, m.z, 3, 0.2, 0.2, 0.2, 0.03);
				if (m.y <= m.targetY || m.life > 70) {
					impactMeteor(m);
					it.remove();
				}
			}
		}

		// Balizas de Fragmentos Estelares (caminando encima se reclaman)
		if (!beacons.isEmpty()) {
			Iterator<StarBeacon> it = beacons.iterator();
			while (it.hasNext()) {
				StarBeacon b = it.next();
				if (now >= b.expiresAt) {
					discardDisplayByUuid(b.level, b.displayUuid);
					it.remove();
					continue;
				}
				b.level.sendParticles(ParticleTypes.END_ROD, b.x, b.y + 0.8, b.z, 4, 0.2, 1.8, 0.2, 0.01);
				for (ServerPlayer p : players) {
					if (p.level() == b.level && p.distanceToSqr(b.x, b.y, b.z) <= 6.25) {
						claimStarBeacon(p, b);
						discardDisplayByUuid(b.level, b.displayUuid);
						it.remove();
						break;
					}
				}
			}
		}

		// Grietas Arcanas (pisan y reciben impulso temporal)
		if (!rifts.isEmpty()) {
			Iterator<ArcaneRift> it = rifts.iterator();
			while (it.hasNext()) {
				ArcaneRift r = it.next();
				if (now >= r.expiresAt) {
					it.remove();
					continue;
				}
				double ang = (tick * 0.35);
				for (int k = 0; k < 4; k++) {
					double a = ang + k * (Math.PI / 2.0);
					r.level.sendParticles(ParticleTypes.WITCH, r.x + Math.cos(a) * 1.4, r.y + 0.3, r.z + Math.sin(a) * 1.4, 2, 0, 0.1, 0, 0.01);
				}
				for (ServerPlayer p : players) {
					if (p.level() == r.level && p.distanceToSqr(r.x, r.y, r.z) <= 4.0) {
						p.addEffect(new MobEffectInstance(MobEffects.HASTE, 30 * 20, 1, false, true));
						p.addEffect(new MobEffectInstance(MobEffects.SPEED, 30 * 20, 1, false, true));
						TextUtil.sendActionBar(p, "✦ Grieta Arcana absorbida (Velocidad II + Prisa II)", ChatFormatting.LIGHT_PURPLE);
						r.level.playSound(null, r.x, r.y, r.z, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.AMBIENT, 0.9f, 1.4f);
						it.remove();
						break;
					}
				}
			}
		}

		// Cintas de Aurora Boreal en lo alto
		if (def.id().equals("aurora_boreal") && tick % 4 == 0) {
			for (ServerPlayer p : players) {
				if (!p.level().dimension().identifier().getPath().equals("overworld")) continue;
				for (int i = 0; i < 8; i++) {
					double px = p.getX() - 14 + i * 4.0;
					double wave = Math.sin((tick * 0.08) + i * 0.7) * 5.0;
					double py = p.getY() + 18.0 + Math.cos((tick * 0.06) + i * 0.5) * 2.5;
					double pz = p.getZ() + wave;
					p.level().sendParticles(i % 2 == 0 ? ParticleTypes.GLOW : ParticleTypes.WAX_OFF, px, py, pz, 3, 0.6, 0.5, 0.6, 0.01);
					p.level().sendParticles(ParticleTypes.SOUL_FIRE_FLAME, px, py - 1.2, pz, 2, 0.5, 0.4, 0.5, 0.01);
				}
			}
		}

		// Hélice arcana alrededor de jugadores durante Tormenta Arcana
		if (def.id().equals("tormenta_arcana") && tick % 4 == 0) {
			for (ServerPlayer p : players) {
				double a = tick * 0.25;
				p.level().sendParticles(ParticleTypes.ENCHANT, p.getX() + Math.cos(a) * 2.0, p.getY() + 1.2, p.getZ() + Math.sin(a) * 2.0, 2, 0, 0.1, 0, 0.02);
				p.level().sendParticles(ParticleTypes.PORTAL, p.getX() - Math.cos(a) * 2.0, p.getY() + 1.4, p.getZ() - Math.sin(a) * 2.0, 2, 0, 0.1, 0, 0.02);
			}
		}
	}

	private void impactMeteor(Meteor m) {
		m.level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, m.x, m.targetY + 0.4, m.z, 1, 0, 0, 0, 0);
		m.level.sendParticles(ParticleTypes.END_ROD, m.x, m.targetY + 0.5, m.z, 25, 2.2, 0.6, 2.2, 0.08);
		m.level.playSound(null, m.x, m.targetY, m.z, SoundEvents.GENERIC_EXPLODE, SoundSource.AMBIENT, 0.6f, 1.3f);

		// Empuje teatral no destructivo a mobs hostiles cercanos
		for (Entity e : m.level.getAllEntities()) {
			if (e instanceof Mob && e.distanceToSqr(m.x, m.targetY, m.z) <= 36.0) {
				double dx = e.getX() - m.x;
				double dz = e.getZ() - m.z;
				double len = Math.max(0.5, Math.hypot(dx, dz));
				e.push(dx / len * 0.8, 0.45, dz / len * 0.8);
			}
		}

		// Crear baliza recolectable (Display TextDisplay 100% vanilla) si no hay muchas activas
		if (beacons.size() < 4) {
			UUID dispId = spawnTextBanner(m.level, m.x, m.targetY + 1.7, m.z,
				Component.literal("✦ Fragmento Estelar (pasa cerca) ✦").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
			beacons.add(new StarBeacon(m.level, m.x, m.targetY, m.z, dispId, System.currentTimeMillis() + 45_000L));
		}
	}

	private void claimStarBeacon(ServerPlayer p, StarBeacon b) {
		p.giveExperiencePoints(12);
		p.addEffect(new MobEffectInstance(MobEffects.LUCK, 120 * 20, 0, false, true));
		p.addEffect(new MobEffectInstance(MobEffects.SPEED, 60 * 20, 0, false, true));
		p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0f, 1.4f);
		p.level().sendParticles(ParticleTypes.END_ROD, p.getX(), p.getY() + 1.0, p.getZ(), 20, 0.5, 0.6, 0.5, 0.08);

		String[] curioIds = {"minecraft:amethyst_shard", "minecraft:glowstone_dust", "minecraft:experience_bottle"};
		String pick = curioIds[rng.nextInt(curioIds.length)];
		Item item = BuiltInRegistries.ITEM.getOptional(Identifier.tryParse(pick)).orElse(null);
		if (item != null) {
			ItemStack st = new ItemStack(item, 1 + rng.nextInt(2));
			if (!p.getInventory().add(st)) {
				p.level().addFreshEntity(new ItemEntity(p.level(), p.getX(), p.getY() + 0.5, p.getZ(), st));
			}
		}
		TextUtil.sendBadge(p, "Meteoro", ChatFormatting.AQUA, "¡Recogiste un Fragmento Estelar (+XP y brillo estelar)!", ChatFormatting.WHITE);
	}

	private UUID spawnTextBanner(ServerLevel lvl, double x, double y, double z, Component text) {
		EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace("text_display")).orElse(null);
		if (type == null || !(type.create(lvl, EntitySpawnReason.EVENT) instanceof Display.TextDisplay disp)) return null;
		disp.setPos(x, y, z);
		disp.setText(text);
		disp.setBillboardConstraints(Display.BillboardConstraints.CENTER);
		disp.addTag(EVENT_TAG);
		lvl.addFreshEntity(disp);
		return disp.getUUID();
	}

	private void discardDisplayByUuid(ServerLevel lvl, UUID id) {
		if (id == null) return;
		Entity ent = lvl.getEntity(id);
		if (ent != null) ent.discard();
	}

	private void runEventWave(EventDef def) {
		if (server == null) return;
		int era = currentEraIndex();
		List<ServerPlayer> survivalPlayers = survivalPlayers();
		if (survivalPlayers.isEmpty()) return;

		switch (def.id()) {
			case "lluvia_meteoros" -> {
				for (ServerPlayer p : survivalPlayers) {
					if (!p.level().dimension().identifier().getPath().equals("overworld")) continue;
					double tx = p.getX() + rng.nextInt(29) - 14;
					double tz = p.getZ() + rng.nextInt(29) - 14;
					double ty = p.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, (int) tx, (int) tz);
					double sy = ty + 28.0;
					double sx = tx - 14.0 + rng.nextInt(9);
					double sz = tz - 10.0 + rng.nextInt(9);
					int steps = 22;
					meteors.add(new Meteor(p.level(), sx, sy, sz, (tx - sx) / steps, (ty - sy) / steps, (tz - sz) / steps, ty));
					p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 25 * 20, 0, false, true));
				}
			}
			case "aurora_boreal" -> {
				float[] pentatonic = {0.8f, 1.0f, 1.12f, 1.33f, 1.5f};
				TextUtil.playSoundAll(server, "minecraft:block.amethyst_block.chime", 0.7f, pentatonic[rng.nextInt(pentatonic.length)]);
				for (ServerPlayer p : survivalPlayers) {
					p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 25 * 20, 0, false, true));
					p.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 12 * 20, 0, false, true));
					p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 12 * 20, 0, false, true));
				}
			}
			case "luna_sangre" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.CRIMSON_SPORE, p.getX(), p.getY() + 1.5, p.getZ(), 32, 5, 2, 5, 0.03);
					p.level().sendParticles(ParticleTypes.ASH, p.getX(), p.getY() + 1.5, p.getZ(), 20, 5, 2, 5, 0.02);
					if (rng.nextInt(2) == 0) spawnVisualLightningNear(p, 16);
				}
				spawnEventHorde(survivalPlayers, era, List.of("zombie", "husk", "skeleton", "creeper"), 2);
				if (!bossSpawnedForCurrentEvent) {
					bossSpawnedForCurrentEvent = true;
					spawnMiniBoss(survivalPlayers.get(rng.nextInt(survivalPlayers.size())), "zombie",
						"⚔ Heraldo de la Luna Carmesí", ChatFormatting.RED, 1.35, 36.0 + era * 4.0);
				}
			}
			case "tormenta_arcana" -> {
				for (ServerPlayer p : survivalPlayers) {
					if (rng.nextBoolean()) spawnVisualLightningNear(p, 18);
					if (rifts.size() < 4 && p.level().dimension().identifier().getPath().equals("overworld")) {
						int rx = (int) Math.floor(p.getX()) + rng.nextInt(21) - 10;
						int rz = (int) Math.floor(p.getZ()) + rng.nextInt(21) - 10;
						int ry = p.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, rx, rz);
						rifts.add(new ArcaneRift(p.level(), rx + 0.5, ry, rz + 0.5, System.currentTimeMillis() + 30_000L));
					}
				}
			}
			case "caravana_mercader" -> {
				for (Entity e : server.overworld().getAllEntities()) {
					if (e instanceof WanderingTrader && e.entityTags().contains(EVENT_TAG)) {
						server.overworld().sendParticles(ParticleTypes.HAPPY_VILLAGER, e.getX(), e.getY() + 1.2, e.getZ(), 10, 0.8, 0.6, 0.8, 0.02);
						server.overworld().sendParticles(ParticleTypes.WAX_ON, e.getX(), e.getY() + 1.0, e.getZ(), 6, 0.6, 0.6, 0.6, 0.02);
					}
				}
			}
			case "veta_resonante" -> {
				for (ServerPlayer p : survivalPlayers) {
					if (p.getY() < 50) {
						p.addEffect(new MobEffectInstance(MobEffects.HASTE, 18 * 20, 1, false, true));
						p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 18 * 20, 0, false, true));
						pulseNearestOre(p);
					}
				}
			}
			case "bendicion_cosecha" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.CHERRY_LEAVES, p.getX(), p.getY() + 2.5, p.getZ(), 24, 5, 1.5, 5, 0.03);
					p.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, p.getX(), p.getY() + 1.0, p.getZ(), 14, 4, 1, 4, 0.02);
					p.addEffect(new MobEffectInstance(MobEffects.SATURATION, 5 * 20, 0, false, false));
					boostNearbyCrops(p);
				}
			}
			case "eclipse_sombras" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.SCULK_SOUL, p.getX(), p.getY() + 1.5, p.getZ(), 20, 4, 1.5, 4, 0.03);
					if (rng.nextInt(3) == 0) p.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 5 * 20, 0, false, true));
				}
				spawnEventHorde(survivalPlayers, era, List.of("skeleton", "bogged", "witch", "enderman"), 2);
				if (!bossSpawnedForCurrentEvent) {
					bossSpawnedForCurrentEvent = true;
					spawnMiniBoss(survivalPlayers.get(rng.nextInt(survivalPlayers.size())), "wither_skeleton",
						"☠ Espectro del Eclipse", ChatFormatting.DARK_PURPLE, 1.4, 44.0 + era * 4.0);
				}
			}
			case "marea_brava" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.SPLASH, p.getX(), p.getY() + 1.0, p.getZ(), 24, 3, 1, 3, 0.1);
					p.level().sendParticles(ParticleTypes.BUBBLE_POP, p.getX(), p.getY() + 1.0, p.getZ(), 14, 2, 1, 2, 0.05);
					p.level().sendParticles(ParticleTypes.NAUTILUS, p.getX(), p.getY() + 1.2, p.getZ(), 8, 2, 1, 2, 0.04);
					p.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE, 20 * 20, 0, false, true));
					p.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, 20 * 20, 0, false, true));
					p.addEffect(new MobEffectInstance(MobEffects.LUCK, 20 * 20, 0, false, true));
				}
			}
			case "niebla_ancestral" -> {
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, p.getX(), p.getY() + 0.5, p.getZ(), 25, 6, 1, 6, 0.01);
					p.level().sendParticles(ParticleTypes.WHITE_ASH, p.getX(), p.getY() + 1.5, p.getZ(), 18, 5, 1.5, 5, 0.02);
				}
				spawnEventHorde(survivalPlayers, era, List.of("skeleton", "stray", "zombie"), 1);
			}
			case "carnaval_miscolandia" -> {
				float[] notes = {1.0f, 1.12f, 1.26f, 1.5f, 1.78f};
				TextUtil.playSoundAll(server, "minecraft:block.note_block.chime", 0.9f, notes[rng.nextInt(notes.length)]);
				TextUtil.spawnCelebrationFireworks(server, 3, new int[]{0xFFD700, 0x00FF88, 0xFF55FF, 0x55FFFF});
				for (ServerPlayer p : survivalPlayers) {
					p.level().sendParticles(ParticleTypes.CHERRY_LEAVES, p.getX(), p.getY() + 3.0, p.getZ(), 30, 5, 1.5, 5, 0.05);
					p.addEffect(new MobEffectInstance(MobEffects.SPEED, 16 * 20, 0, false, true));
					p.addEffect(new MobEffectInstance(MobEffects.JUMP_BOOST, 16 * 20, 0, false, true));
					p.addEffect(new MobEffectInstance(MobEffects.LUCK, 20 * 20, 0, false, true));
				}
			}
			case "furia_pregonero" -> {
				spawnEventHorde(survivalPlayers, Math.max(2, era), List.of("zombie", "pillager", "skeleton"), 2);
				if (!bossSpawnedForCurrentEvent) {
					bossSpawnedForCurrentEvent = true;
					spawnMiniBoss(survivalPlayers.get(rng.nextInt(survivalPlayers.size())), "vindicator",
						"📢 El Pregonero Furioso", ChatFormatting.LIGHT_PURPLE, 1.3, 40.0);
				}
			}
			default -> {}
		}
	}

	private void spawnCaravan() {
		List<ServerPlayer> players = survivalPlayers();
		if (players.isEmpty()) return;
		ServerPlayer target = players.get(rng.nextInt(players.size()));
		ServerLevel lvl = target.level();
		int x = (int) Math.floor(target.getX()) + 12;
		int z = (int) Math.floor(target.getZ()) + 6;
		int y = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);

		EntityType<?> traderType = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace("wandering_trader")).orElse(null);
		if (traderType != null && traderType.create(lvl, EntitySpawnReason.EVENT) instanceof WanderingTrader trader) {
			trader.setPos(x + 0.5, y, z + 0.5);
			trader.addTag(EVENT_TAG);
			trader.setCustomName(Component.literal("✦ Mercader de las Rutas Antiguas").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
			trader.setCustomNameVisible(true);
			trader.setDespawnDelay(5000);
			lvl.addFreshEntity(trader);
			bossBarNote = "X " + x + ", Z " + z;
			TextUtil.broadcastBadge(server, "Caravana", ChatFormatting.GOLD,
				"Un Mercader Ceremonial acampa cerca de X " + x + ", Y " + y + ", Z " + z + " (" + lvl.dimension().identifier().getPath() + ").", ChatFormatting.WHITE);
		}
		EntityType<?> llamaType = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.withDefaultNamespace("trader_llama")).orElse(null);
		if (llamaType != null) {
			for (int i = -1; i <= 1; i += 2) {
				if (llamaType.create(lvl, EntitySpawnReason.EVENT) instanceof Entity llama) {
					llama.setPos(x + 0.5 + i * 2, y, z + 1.5);
					llama.addTag(EVENT_TAG);
					lvl.addFreshEntity(llama);
				}
			}
		}
	}

	private void pulseNearestOre(ServerPlayer p) {
		ServerLevel lvl = p.level();
		BlockPos center = p.blockPosition();
		BlockPos found = null;
		double bestDist = Double.MAX_VALUE;
		for (int dx = -12; dx <= 12; dx += 2) {
			for (int dy = -6; dy <= 6; dy += 2) {
				for (int dz = -12; dz <= 12; dz += 2) {
					BlockPos bp = center.offset(dx, dy, dz);
					String bid = BuiltInRegistries.BLOCK.getKey(lvl.getBlockState(bp).getBlock()).getPath();
					if (bid.endsWith("_ore") || bid.equals("ancient_debris")) {
						double d2 = bp.distSqr(center);
						if (d2 < bestDist) { bestDist = d2; found = bp; }
					}
				}
			}
		}
		if (found != null) {
			double dx = (found.getX() + 0.5) - p.getX();
			double dy = (found.getY() + 0.5) - (p.getY() + 1.0);
			double dz = (found.getZ() + 0.5) - p.getZ();
			for (int s = 1; s <= 5; s++) {
				double f = s / 6.0;
				lvl.sendParticles(ParticleTypes.ELECTRIC_SPARK, p.getX() + dx * f, p.getY() + 1.0 + dy * f, p.getZ() + dz * f, 4, 0.15, 0.15, 0.15, 0.01);
			}
			lvl.sendParticles(ParticleTypes.WAX_ON, found.getX() + 0.5, found.getY() + 0.5, found.getZ() + 0.5, 10, 0.3, 0.3, 0.3, 0.02);
			p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.6f, 1.35f);
		}
	}

	private void spawnMiniBoss(ServerPlayer target, String mobId, String title, ChatFormatting color, double scale, double hp) {
		ServerLevel lvl = target.level();
		if (!lvl.dimension().identifier().getPath().equals("overworld")) return;
		int sx = (int) Math.floor(target.getX()) + 12;
		int sz = (int) Math.floor(target.getZ()) - 10;
		int sy = lvl.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sx, sz);
		if (!lvl.getBlockState(new BlockPos(sx, sy - 1, sz)).isSolid()) return;

		EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.tryParse("minecraft:" + mobId)).orElse(null);
		if (type == null || !(type.create(lvl, EntitySpawnReason.EVENT) instanceof Mob boss)) return;
		boss.setPos(sx + 0.5, sy, sz + 0.5);
		boss.addTag(EVENT_TAG);
		boss.addTag(BOSS_TAG);
		boss.setCustomName(Component.literal(title).withStyle(color, ChatFormatting.BOLD));
		boss.setCustomNameVisible(true);
		boss.setGlowingTag(true);
		AttributeInstance maxHp = boss.getAttribute(Attributes.MAX_HEALTH);
		if (maxHp != null) maxHp.setBaseValue(hp);
		boss.setHealth((float) hp);
		AttributeInstance sc = boss.getAttribute(Attributes.SCALE);
		if (sc != null) sc.setBaseValue(scale);
		equipZeroDropGear(boss, mobId, 4);
		lvl.addFreshEntity(boss);
		TextUtil.broadcastBadge(server, "Jefe", color, "¡Apareció " + title + " cerca de " + target.getGameProfile().name() + "!", ChatFormatting.WHITE);
	}

	private void boostNearbyCrops(ServerPlayer p) {
		ServerLevel lvl = p.level();
		BlockPos center = p.blockPosition();
		for (int i = 0; i < 8; i++) {
			BlockPos bp = center.offset(rng.nextInt(13) - 6, rng.nextInt(5) - 2, rng.nextInt(13) - 6);
			BlockState bs = lvl.getBlockState(bp);
			if (bs.getBlock() instanceof CropBlock crop) {
				crop.growCrops(lvl, bp, bs);
				lvl.sendParticles(ParticleTypes.HAPPY_VILLAGER, bp.getX() + 0.5, bp.getY() + 0.5, bp.getZ() + 0.5, 4, 0.2, 0.2, 0.2, 0.01);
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
				if (!lvl.getBlockState(new BlockPos(sx, sy - 1, sz)).isSolid()) continue;

				String mobId = mobPool.get(rng.nextInt(mobPool.size()));
				EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.tryParse("minecraft:" + mobId)).orElse(null);
				if (type == null || !(type.create(lvl, EntitySpawnReason.EVENT) instanceof Mob mob)) continue;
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
		} else if (mobId.equals("vindicator")) {
			setZeroDropItem(mob, EquipmentSlot.MAINHAND, "minecraft:iron_axe");
		} else if (mobId.equals("zombie") || mobId.equals("husk") || mobId.equals("wither_skeleton")) {
			setZeroDropItem(mob, EquipmentSlot.MAINHAND, era >= 2 ? "minecraft:iron_sword" : "minecraft:stone_sword");
		}
		mob.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 300 * 20, 0, false, false));
	}

	private void setZeroDropItem(Mob mob, EquipmentSlot slot, String itemId) {
		Item item = BuiltInRegistries.ITEM.getOptional(Identifier.tryParse(itemId)).orElse(null);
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

	private void cleanupEventEntities() {
		if (server == null) return;
		for (ServerLevel lvl : server.getAllLevels()) {
			List<Entity> toRemove = new ArrayList<>();
			for (Entity e : lvl.getAllEntities()) {
				if (e.entityTags().contains(EVENT_TAG) && !(e instanceof ServerPlayer)) toRemove.add(e);
			}
			for (Entity e : toRemove) {
				if (e instanceof WanderingTrader) {
					lvl.sendParticles(ParticleTypes.PORTAL, e.getX(), e.getY() + 1.0, e.getZ(), 20, 0.4, 0.8, 0.4, 0.1);
				}
				e.discard();
			}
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
