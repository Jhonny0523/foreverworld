package com.miscolandia.religion;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.miscolandia.config.ModConfig;
import com.miscolandia.supabase.SupabaseService;
import com.miscolandia.util.TextUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class ReligionService {
	public record Sanctuary(
		String id,
		String kind, // "altar" | "academia"
		String name,
		String ownerPid,
		String ownerNick,
		String creedLabel,
		String dimension,
		int x,
		int y,
		int z
	) {}

	public record DevotionView(String path, String creed, String stage, String title, int level, int total, int offerings, int studies, String faithName, String deities) {}

	private static final long BLESSING_COOLDOWN_MS = 20 * 60_000L;

	private final ModConfig cfg;
	private final SupabaseService supa;
	private final List<Sanctuary> sanctuaries = new ArrayList<>();
	private final Map<String, Long> blessingCooldown = new ConcurrentHashMap<>();
	private final Map<String, Long> sanctuaryWelcomeCooldown = new ConcurrentHashMap<>();
	private int tickCount = 0;

	public ReligionService(ModConfig cfg, SupabaseService supa) {
		this.cfg = cfg;
		this.supa = supa;
		loadSanctuaries();
	}

	public void onServerTick(MinecraftServer server) {
		tickCount++;
		if (tickCount % 40 != 0 || server == null) return; // cada 2s, súper liviano

		// 1) Aura de altares y academias consagradas (0 bloques custom, 100% particulas vanilla)
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			String dim = p.level().dimension().identifier().getPath();
			for (Sanctuary s : sanctuariesSnapshot()) {
				if (!s.dimension().equals(dim)) continue;
				double d2 = p.distanceToSqr(s.x() + 0.5, s.y() + 0.5, s.z() + 0.5);
				if (d2 <= 100.0) {
					boolean isAltar = "altar".equals(s.kind());
					p.level().sendParticles(
						isAltar ? ParticleTypes.ENCHANT : ParticleTypes.END_ROD,
						s.x() + 0.5, s.y() + 1.1, s.z() + 0.5, 4, 0.35, 0.35, 0.35, 0.02);
					if (isAltar) {
						p.level().sendParticles(ParticleTypes.SOUL_FIRE_FLAME, s.x() + 0.5, s.y() + 0.9, s.z() + 0.5, 1, 0.15, 0.1, 0.15, 0.0);
					} else {
						p.level().sendParticles(ParticleTypes.WAX_OFF, s.x() + 0.5, s.y() + 0.9, s.z() + 0.5, 2, 0.25, 0.25, 0.25, 0.01);
					}
					if (d2 <= 36.0) {
						String wKey = p.getGameProfile().name().toLowerCase() + "|" + s.id();
						long now = System.currentTimeMillis();
						if (now - sanctuaryWelcomeCooldown.getOrDefault(wKey, 0L) > 90_000L) {
							sanctuaryWelcomeCooldown.put(wKey, now);
							TextUtil.sendActionBar(p, (isAltar ? "✦ Altar de " + s.creedLabel() : "🏛 Academia " + s.name()) + " · " + s.name(),
								isAltar ? ChatFormatting.LIGHT_PURPLE : ChatFormatting.AQUA);
						}
					}
				}
			}
		}

		// 2) Ambiente estacional SOLO cuando el administrador lo enciende manualmente con /temporada
		if (cfg.holidayAtmosphereEnabled && cfg.activeSeason != null && !"off".equalsIgnoreCase(cfg.activeSeason) && tickCount % 80 == 0) {
			String season = cfg.activeSeason.toLowerCase();
			for (ServerPlayer p : server.getPlayerList().getPlayers()) {
				if (!p.level().dimension().identifier().getPath().equals("overworld")) continue;
				switch (season) {
					case "diciembre", "navidad" -> {
						p.level().sendParticles(ParticleTypes.SNOWFLAKE, p.getX(), p.getY() + 3.2, p.getZ(), 8, 5.0, 2.0, 5.0, 0.01);
						p.level().sendParticles(ParticleTypes.END_ROD, p.getX(), p.getY() + 2.5, p.getZ(), 2, 3.5, 1.0, 3.5, 0.01);
					}
					case "velitas" -> {
						p.level().sendParticles(ParticleTypes.SMALL_FLAME, p.getX(), p.getY() + 1.8, p.getZ(), 5, 4.0, 1.2, 4.0, 0.01);
						p.level().sendParticles(ParticleTypes.END_ROD, p.getX(), p.getY() + 2.2, p.getZ(), 2, 3.5, 1.0, 3.5, 0.01);
					}
					case "halloween" -> {
						p.level().sendParticles(ParticleTypes.WITCH, p.getX(), p.getY() + 2.0, p.getZ(), 5, 4.0, 1.2, 4.0, 0.02);
						p.level().sendParticles(ParticleTypes.SOUL_FIRE_FLAME, p.getX(), p.getY() + 1.4, p.getZ(), 3, 3.5, 1.0, 3.5, 0.01);
					}
					case "amor_amistad" -> {
						p.level().sendParticles(ParticleTypes.HEART, p.getX(), p.getY() + 2.2, p.getZ(), 3, 3.5, 1.0, 3.5, 0.02);
						p.level().sendParticles(ParticleTypes.CHERRY_LEAVES, p.getX(), p.getY() + 3.0, p.getZ(), 8, 4.5, 1.5, 4.5, 0.02);
					}
					default -> p.level().sendParticles(ParticleTypes.HAPPY_VILLAGER, p.getX(), p.getY() + 2.4, p.getZ(), 5, 4.0, 1.0, 4.0, 0.01);
				}
			}
		}
	}

	public DevotionView getPlayerDevotion(JsonObject state, ServerPlayer player) {
		String nick = player.getGameProfile().name();
		String pid = supa.resolvePlayerPid(nick, state);
		if (pid == null) {
			return new DevotionView(null, null, "filosofo", "Consejero", 0, 0, 0, 0, "", "");
		}
		JsonObject dev = state != null && state.has("devotion") && state.getAsJsonObject("devotion").has(pid)
			? state.getAsJsonObject("devotion").getAsJsonObject(pid) : new JsonObject();
		JsonObject rels = state != null && state.has("religions") && state.get("religions").isJsonObject()
			? state.getAsJsonObject("religions") : new JsonObject();

		String rawCreed = dev.has("creed") && dev.get("creed").isJsonPrimitive() ? dev.get("creed").getAsString().trim() : "";
		boolean hasOwnNames = rels.has(pid) && rels.get(pid).isJsonObject()
			&& rels.getAsJsonObject(pid).has("names") && !rels.getAsJsonObject(pid).get("names").getAsString().isBlank();
		String creed = !rawCreed.isBlank() ? rawCreed : (hasOwnNames ? pid : "");
		String path = "razon".equals(creed) ? "razon" : (!creed.isBlank() && rels.has(creed) ? "fe" : null);

		int level = 0;
		if (dev.has("marks") && dev.get("marks").isJsonObject()) {
			for (Map.Entry<String, JsonElement> e : dev.getAsJsonObject("marks").entrySet()) {
				if (e.getValue().isJsonPrimitive() && e.getValue().getAsBoolean()) level++;
			}
		}
		int total = "razon".equals(path) ? Math.max(5, supa.getReasonMilestonesCount()) : ("fe".equals(path) ? Math.max(5, supa.getFaithMilestonesCount()) : 0);
		int offerings = dev.has("offerings") ? dev.get("offerings").getAsInt() : 0;
		int studies = dev.has("studies") ? dev.get("studies").getAsInt() : 0;

		JsonObject rNode = !creed.isBlank() && rels.has(creed) && rels.get(creed).isJsonObject()
			? rels.getAsJsonObject(creed) : (rels.has(pid) && rels.get(pid).isJsonObject() ? rels.getAsJsonObject(pid) : null);
		String faithName = rNode != null && rNode.has("faith") ? rNode.get("faith").getAsString().trim() : "";
		String deities = rNode != null && rNode.has("names") ? rNode.get("names").getAsString().trim() : "";

		String stage = "filosofo";
		String title = "Consejero";
		if ("razon".equals(path)) {
			stage = "razon";
			title = level >= 3 ? "Rector Filósofo" : "Consejero";
		} else if ("fe".equals(path) && level >= 2) {
			stage = "sacerdote";
			title = faithName.isBlank() ? "Sacerdote" : "Sacerdote · " + faithName;
		} else if ("fe".equals(path) || (rNode != null && (!faithName.isBlank() || !deities.isBlank()))) {
			stage = "guia";
			title = faithName.isBlank() ? "Guía Espiritual" : "Guía · " + faithName;
		}
		return new DevotionView(path, creed, stage, title, level, total, offerings, studies, faithName, deities);
	}

	public synchronized Sanctuary findNearbyMatching(ServerPlayer p, String expectedKind) {
		String dim = p.level().dimension().identifier().getPath();
		for (Sanctuary s : sanctuaries) {
			if (!s.kind().equals(expectedKind) || !s.dimension().equals(dim)) continue;
			if (p.distanceToSqr(s.x() + 0.5, s.y() + 0.5, s.z() + 0.5) <= 100.0) return s;
		}
		return null;
	}

	public synchronized String consecrateHere(ServerPlayer player, String kind, String customName, JsonObject state) {
		DevotionView dv = getPlayerDevotion(state, player);
		String pid = supa.resolvePlayerPid(player.getGameProfile().name(), state);
		if (pid == null) pid = player.getGameProfile().name();
		String label = "altar".equals(kind)
			? (!dv.faithName().isBlank() ? dv.faithName() : "Fe de " + player.getGameProfile().name())
			: "La Razón";
		String finalName = (customName == null || customName.isBlank())
			? (("altar".equals(kind) ? "Altar de " : "Academia de ") + player.getGameProfile().name())
			: TextUtil.truncate(customName.trim(), 50);

		int x = (int) Math.floor(player.getX());
		int y = (int) Math.floor(player.getY());
		int z = (int) Math.floor(player.getZ());
		String dim = player.level().dimension().identifier().getPath();
		Sanctuary s = new Sanctuary("s-" + System.currentTimeMillis(), kind, finalName, pid, player.getGameProfile().name(), label, dim, x, y, z);
		sanctuaries.add(s);
		saveSanctuaries();

		ServerLevel lvl = player.level();
		lvl.sendParticles("altar".equals(kind) ? ParticleTypes.ENCHANT : ParticleTypes.END_ROD, x + 0.5, y + 1.0, z + 0.5, 25, 0.7, 0.8, 0.7, 0.08);
		lvl.playSound(null, x + 0.5, y + 0.5, z + 0.5, SoundEvents.BEACON_ACTIVATE, SoundSource.AMBIENT, 0.8f, 1.2f);
		return finalName + " (" + x + ", " + y + ", " + z + " · " + dim + ")";
	}

	public synchronized boolean removeNearestOwned(ServerPlayer player, String kind) {
		String dim = player.level().dimension().identifier().getPath();
		String nick = player.getGameProfile().name();
		Sanctuary hit = null;
		double best = 144.0;
		for (Sanctuary s : sanctuaries) {
			if (!s.kind().equals(kind) || !s.dimension().equals(dim) || !s.ownerNick().equalsIgnoreCase(nick)) continue;
			double d2 = player.distanceToSqr(s.x() + 0.5, s.y() + 0.5, s.z() + 0.5);
			if (d2 < best) { best = d2; hit = s; }
		}
		if (hit == null) return false;
		sanctuaries.remove(hit);
		saveSanctuaries();
		return true;
	}

	public synchronized List<Sanctuary> listSanctuaries(String kindFilter) {
		return sanctuaries.stream()
			.filter(s -> kindFilter == null || kindFilter.isBlank() || s.kind().equals(kindFilter))
			.toList();
	}

	public String castBlessing(ServerPlayer player, JsonObject state) {
		DevotionView dv = getPlayerDevotion(state, player);
		if (dv.level() < 2) {
			return "Necesitas al menos 2 hitos de convicción en la web (llevas " + dv.level() + "/" + dv.total() + ") para invocar /bendicion.";
		}
		String key = player.getGameProfile().name().toLowerCase();
		long now = System.currentTimeMillis();
		Long prev = blessingCooldown.get(key);
		if (prev != null && (now - prev) < BLESSING_COOLDOWN_MS) {
			long mins = Math.max(1, (BLESSING_COOLDOWN_MS - (now - prev)) / 60_000L);
			return "Espera ~" + mins + " min antes de volver a invocar tu bendición ceremonial.";
		}
		blessingCooldown.put(key, now);
		player.addEffect(new MobEffectInstance(MobEffects.LUCK, 120 * 20, 0, false, true));
		player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 120 * 20, 0, false, true));
		player.level().sendParticles("razon".equals(dv.path()) ? ParticleTypes.END_ROD : ParticleTypes.ENCHANT,
			player.getX(), player.getY() + 1.2, player.getZ(), 24, 0.6, 0.8, 0.6, 0.08);
		player.level().playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.9f, 1.25f);
		return "OK:" + dv.title();
	}

	private synchronized List<Sanctuary> sanctuariesSnapshot() {
		return new ArrayList<>(sanctuaries);
	}

	private void loadSanctuaries() {
		JsonObject obj = cfg.readStateJson("altars.json");
		if (obj.has("items") && obj.get("items").isJsonArray()) {
			for (JsonElement el : obj.getAsJsonArray("items")) {
				if (!el.isJsonObject()) continue;
				JsonObject o = el.getAsJsonObject();
				sanctuaries.add(new Sanctuary(
					o.has("id") ? o.get("id").getAsString() : "",
					o.has("kind") ? o.get("kind").getAsString() : "altar",
					o.has("name") ? o.get("name").getAsString() : "Santuario",
					o.has("ownerPid") ? o.get("ownerPid").getAsString() : "",
					o.has("ownerNick") ? o.get("ownerNick").getAsString() : "",
					o.has("creedLabel") ? o.get("creedLabel").getAsString() : "",
					o.has("dimension") ? o.get("dimension").getAsString() : "overworld",
					o.has("x") ? o.get("x").getAsInt() : 0,
					o.has("y") ? o.get("y").getAsInt() : 64,
					o.has("z") ? o.get("z").getAsInt() : 0
				));
			}
		}
	}

	private void saveSanctuaries() {
		JsonObject obj = new JsonObject();
		obj.add("items", ModConfig.GSON.toJsonTree(sanctuaries));
		cfg.writeStateJson("altars.json", obj);
	}
}
